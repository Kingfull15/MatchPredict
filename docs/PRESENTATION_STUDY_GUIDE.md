# MatchPredict: Presentation Study Guide

**Purpose:** prepare you to demo MatchPredict on a real phone with live football data, and to
answer questions about how each part works *in the code*, with the file open in front of you.

**How to read it.** Do sections 1 to 3 first (the story and the numbers). Then read section 5
(code walkthroughs) with the code open in your IDE. Rehearse the demo (section 8) at least once.
Skim the Q&A (section 9) last, out loud.

**Line numbers** are from the working tree on 2026-12-22. If a file
was edited after that, the line may be off by a few. Search for the method name instead.

**Contents**

1. [The 60-second pitch](#1-the-60-second-pitch)
2. [Numbers and facts to memorise](#2-numbers-and-facts-to-memorise)
3. [Architecture](#3-architecture)
4. [Technology choices and why](#4-technology-choices-and-why)
5. [Code walkthroughs](#5-code-walkthroughs)
6. [End-to-end flows tied to the code](#6-end-to-end-flows-tied-to-the-code)
7. [Reliability and security in one place](#7-reliability-and-security-in-one-place)
8. [The demo: real phone, real football data](#8-the-demo-real-phone-real-football-data)
9. [Questions and answers](#9-questions-and-answers)
10. [Honest limitations, and how to say them](#10-honest-limitations-and-how-to-say-them)
11. [Cheat sheets](#11-cheat-sheets)

---

## 1. The 60-second pitch

> MatchPredict is a football score-prediction game for groups of friends. You register in the
> Android app, create a private league or join one with a 6-character code, and every day you
> predict the scores of that day's real matches. Predictions lock at the first kickoff. After the
> games you get 3 points for the exact score and 1 point for the right outcome, plus 14
> achievements, a leaderboard, and three kinds of chat.
>
> What makes it technically interesting is that it is a **distributed system**. There is no
> single backend. Server 1 fetches real match data. Server 2 handles accounts and leagues. And
> **every league runs as its own server**, in production its own Kubernetes pod with its own
> volume, and the phone talks to that league server directly. All parts speak a small protocol I
> designed: length-prefixed JSON over raw TCP, with reliable delivery between servers.

Three things to land in the first minute: **(1)** it is distributed, **(2)** one server per
league, **(3)** a custom protocol with guaranteed delivery.

---

## 2. Numbers and facts to memorise

| Fact | Value |
|---|---|
| Programs | 4: Server 1, Server 2, League server (one per league), Android app. Plus a shared library `common` |
| Gradle modules | 5: `common`, `server1`, `server2`, `league-server`, `client-android` |
| Language | Java everywhere. Servers: JDK 21. `common` and the app: Java 17 |
| Size | 116 Java files in git; about 9,100 lines of Java including tests |
| Ports | Server 2: **7000**. Server 1: **7001**. League servers: 32000-32099 (local processes) or 30100-30119 (local k3s) |
| Databases | PostgreSQL for Server 1 (dev port 5433) and Server 2 (dev port 5434). **H2** file database per league. **Room (SQLite)** on the phone for chat history |
| Scoring | Exact score **3**, right outcome **1**, otherwise 0. Only the 90-minute score |
| Schedule (Europe/Skopje) | **08:00** fetch matches, **01:00** fetch results, retry every **30 min**, **06:00** last attempt, then void the rest |
| Lock | The **earliest kickoff** among that league's matches that day |
| Achievements | **14** |
| Competitions in code | **7**: CL, EL, UECL, PL, PD (La Liga), BL1 (Bundesliga), SA. On the free API plan EL and UECL fail (see section 10) |
| Frame | 4-byte big-endian length + UTF-8 JSON. Max **1 MiB** |
| Message kinds | **Request** (gets an answer), **Packet** (gets an ACK), **Push** (fire and forget) |
| Passwords | BCrypt, cost **11**. 6+ characters, at most 72 bytes |
| Sessions | 32 random bytes; server stores only the **SHA-256**; valid **30 days** |
| Join code | 6 characters from a 32-character alphabet (no `0 O 1 I`), so 32^6 values |
| Tests | 52: 51 pass, 1 skipped (`KubernetesIT`, needs the cluster). Run on 2026-12-22 |
| Reconcile loop | Every **30 s** on Server 2 |
| Delivery loops | Server 1 outbox: every **500 ms**. Server 2 per-league queue: retry every **3 s**, ACK timeout **10 s** |

---

## 3. Architecture

### 3.1 The four programs

| Program | Module | Count | One-line role |
|---|---|---|---|
| **Server 1** | `server1` | 1 | Gets matches and results from football-data.org and hands them out, one packet per league |
| **Server 2** | `server2` | 1 | Front door: accounts, sessions, leagues, join requests, global chat, relay, and **starts the league servers** |
| **League server** | `league-server` | 1 per league | Predictions, scoring, leaderboard, achievements, league chat and private chat for one league |
| **Android app** | `client-android` | many | The UI. Talks to Server 2 and directly to each of the user's league servers |

### 3.2 Who talks to whom

```
 football-data.org  (public HTTPS API)
        ^
        | HTTPS, X-Auth-Token, rate-limited
 +------+-------+   TCP :7001    +------------------+   TCP :7000    +---------------------+
 |   Server 1   |<-------------->|     Server 2     |<-------------->|    League server    |
 |  matches &   |  Server 2 dials|  accounts,       | league server  |  (one per league)   |
 |  results     |  Server 1      |  leagues, relay, | dials Server 2 |  H2 file database   |
 |  PostgreSQL  |                |  global chat,    |                +----------^----------+
 +--------------+                |  launches leagues|                           |
                                 |  PostgreSQL      |                           | TCP, direct
                                 +--------^---------+                           | (address given
                                          | TCP :7000                           |  by Server 2)
                                 +--------+-------------------------------------+---+
                                 |                  Android app                      |
                                 |  1 connection to Server 2 + 1 per league          |
                                 |  Room database keeps chat history on the phone    |
                                 +---------------------------------------------------+
```

Points an examiner may probe:

- **Server 2 dials Server 1**, not the other way round. Server 1 only answers.
- **A league server dials Server 2.** Server 2 never needs to know the league server's address.
- **The phone dials league servers directly.** Server 2 only tells it `host` and `port`
  (`LeagueInfo`, built in `Server2.java:472`). Server 2 is *not* in the path for predictions,
  leaderboard or league/private chat.
- Everything between our own parts is **raw TCP**. HTTP is used only to call football-data.org.

### 3.3 Who owns which data

| Data | Owner | Where |
|---|---|---|
| Users, password hashes, sessions | Server 2 | PostgreSQL `server2` |
| Leagues, members, join requests, ports, league tokens | Server 2 | PostgreSQL `server2` |
| Copy of "which league follows which competitions" | Server 1 | PostgreSQL `server1` |
| Match days, job log, outgoing packet queue (outbox) | Server 1 | PostgreSQL `server1` |
| Predictions, points, achievements, today's matches | League server | H2 file in the league's `/data` volume |
| Private messages **in transit only** | League server | H2, deleted once the phone has them |
| **Chat history** | The phone | Room (SQLite) |
| Session token | The phone | AES-GCM encrypted, key in the Android Keystore |

Why this matters: each server owns its data. Nobody reaches into another server's database.
They exchange messages only.

### 3.4 Repository layout

```
MatchPredict/
├── common/          Protocol, networking classes, DTOs, config helpers (Java 17, used by all)
├── server1/         Matches and results
├── server2/         Gateway and orchestrator
├── league-server/   One-per-league server
├── client-android/  The app
├── deploy/          Base image Dockerfile, k3s registry config, two-VM files
├── scripts/         start-db.sh, server1.sh, server2.sh, phone-usb.sh, k8s-up.sh, ...
├── docs/            Plan, setup guide, handoff, overview, wireframes
├── config/          secrets.env.example (real secrets.env is git-ignored)
├── docker-compose.yml   The two PostgreSQL containers
└── gradle/libs.versions.toml   Every dependency version in one place
```

---

## 4. Technology choices and why

| Choice | Why (say this) |
|---|---|
| **Java everywhere** | One language means the `common` module (protocol and message classes) is literally the same code in servers and app, so they cannot disagree about message format |
| **Raw TCP + length-prefixed JSON** | Needs two-way messaging: servers must *push* "new day" and "new message" to the phone without being asked. Plain HTTP would need polling or WebSocket. A small custom protocol gives push, many requests on one connection, and full control. The `Transport` interface hides the wire, so TLS or WebSocket could replace TCP without touching the rest |
| **PostgreSQL** (Server 1, 2) | Real relational database for accounts and leagues; transactions and unique constraints do real work (see 5.3) |
| **H2 per league** | An embedded database in one file on the league's volume. No extra process per league, which is what makes "one server per league" cheap |
| **Flyway** | Versioned, repeatable schema migrations (`V1__init.sql`, `V2__...`). The server upgrades its own schema on startup |
| **HikariCP** | Connection pool; opening a PostgreSQL connection per query is expensive |
| **BCrypt** | Deliberately slow, salted hash, so a stolen password table is hard to crack |
| **Jackson** | JSON mapping for all messages. Configured to ignore unknown fields so slightly different versions still talk |
| **Kubernetes (k3s)** | One pod per league gives isolation: a broken or busy league cannot hurt others; each has its own volume and resource limits. k3s is a small single-node Kubernetes. Driven from Java with the fabric8 client |
| **docker-java** | Server 2 builds and pushes the small per-league image itself |
| **Room** | Android's SQLite wrapper with compile-time-checked SQL. Chat history lives only on the phone, by design |
| **ViewModel + LiveData** | Screen state survives rotation; screens just observe and redraw |
| **Testcontainers** | End-to-end tests run against a real PostgreSQL in Docker, not a fake |

Library versions are all in `gradle/libs.versions.toml` (Jackson 2.22, HikariCP 7.1, Flyway 13.13,
PostgreSQL driver 42.7, H2 2.4, BCrypt 0.10, fabric8 7.9, docker-java 3.7, Material 1.13,
Room 2.8, JUnit 6, Testcontainers 2.0).

---

## 5. Code walkthroughs

Each walkthrough has: where to open, what to say, the key lines, and the questions likely to
follow. Paths are relative to the repo root; `…/` stands for `src/main/java/com/matchpredict/`.

### 5.1 The protocol (`common/`)

#### 5.1.1 Frames: `common/…/common/protocol/FrameCodec.java`

Open it first. It is 38 lines and is the base of everything.

```java
public static void write(DataOutputStream out, Envelope envelope) throws IOException {
    byte[] body = Json.MAPPER.writeValueAsBytes(envelope);
    if (body.length > MAX_FRAME_BYTES) throw new IOException("Frame too large: " + body.length);
    out.writeInt(body.length);   // 4-byte big-endian length
    out.write(body);
    out.flush();
}

public static Envelope read(DataInputStream in) throws IOException {
    int length = in.readInt();
    if (length <= 0 || length > MAX_FRAME_BYTES) throw new IOException("Invalid frame length: " + length);
    byte[] body = new byte[length];
    in.readFully(body);          // blocks until the whole body has arrived
    ...
}
```

Lines: `MAX_FRAME_BYTES = 1 MiB` at `:9`; `write` at `:14`; `read` at `:25`.

**Say:** TCP is a stream of bytes with no message boundaries. So every message is prefixed with
its length. The reader reads 4 bytes, learns the length N, then `readFully` N bytes. That keeps
messages from merging or being cut in half. The 1 MiB cap and the `length <= 0` check stop a bad
or hostile peer from making the server allocate gigabytes.

#### 5.1.2 The Envelope: `…/protocol/Envelope.java`

Four fields: `type`, `requestId`, `packetId`, `payload` (arbitrary JSON). `payload` is a Jackson
`JsonNode`, so the envelope doesn't need to know every message class; the receiver turns the
payload into the right DTO with `Json.read(message.payload, SomeDto.class)`.

All message type names are string constants in `MessageType.java`. All error codes are in
`ErrorCode.java`; the app maps them to translated texts (`ui/Texts.java`).

#### 5.1.3 The three message kinds: `…/net/Connection.java`

This is the most important class in the project. Know it well.

| Kind | Send with | Reply | Used for |
|---|---|---|---|
| **Request** | `request(...)` `:62` | `RESPONSE` or `ERROR`, matched by `requestId` | Anything the app asks, e.g. `LOGIN`, `GET_DAY` |
| **Packet** | `sendPacket(...)` `:73` | `ACK` with the same `packetId` | Data that must not be lost: matches, results, member changes |
| **Push** | `push(...)` `:79` | none | Notifications: `DAY_CHANGED`, `GLOBAL_MESSAGE`, ... |

How it works inside:

- **Two maps of waiting futures**, `pendingRequests` and `pendingPackets` (`:38-39`). Sending a
  request puts a `CompletableFuture` in the map under its id and waits (`await`, `:134`) with a
  timeout. When the reply arrives the future is completed.
- **One reader thread** runs `readLoop` (`:170`) and calls `dispatch` (`:188`). `dispatch`
  completes the waiting future immediately for `RESPONSE`, `ERROR` and `ACK`. Everything else
  goes to the handler thread.
- **One single-thread executor** for incoming work: `handlerThread` (`:41`). So messages from
  one peer are handled **one at a time, in arrival order**. And because the reader is a separate
  thread, a handler can itself send a request and wait for its answer without blocking the
  reader (otherwise it would deadlock). *Cost:* a slow handler delays later messages on the same
  connection (a known limit, section 10).
- `handle` (`:223`) calls the `MessageHandler`. Return value becomes a `RESPONSE`; for a packet
  a normal return becomes an `ACK`; a `ServiceException(code, message)` becomes an `ERROR` with
  a machine-readable code; any other exception becomes a generic `INTERNAL` error.
- **Attachment** (`:44`, `attachment()`/`attach()`): a free slot where the server remembers who
  is on the other end (a logged-in user, a league link, a verified Server 2). Nothing is
  allowed before it is set, other than login/hello.
- On `close()` (`:107`) all waiting futures fail, and `onClose` listeners run.

**Likely questions:** *Why one handler thread?* Simple ordering and no races. *What if the ACK is
lost?* The sender times out and sends the same packet again; the receiver recognises the
`packetId` (see 5.4.2). *Why a requestId?* Many requests can be in flight on one connection;
the id pairs each answer with its question.

Supporting classes (all in `…/net/`):

| Class | What it does |
|---|---|
| `Transport` / `TcpTransport` | The only code that knows about sockets. TCP_NODELAY and keep-alive on, 5 s connect timeout |
| `SocketServer` | Accept loop used by all three servers; can bind several addresses on one port; keeps the set of live connections |
| `PersistentConnection` | A connection to another *server* that **reconnects forever** and re-runs a setup step (the hello) each time |
| `MessageHandler` | One-method interface: `Object handle(Connection, Envelope)` |
| `ServiceException` | An expected failure carrying an `ErrorCode` |

`PersistentConnection.run()` (`:52`): connect, run `setup` (the hello), wait until the
connection is lost (`CountDownLatch`), then sleep and retry with **exponential backoff** from
500 ms to 10 s (`MIN_DELAY_MS`, `MAX_DELAY_MS` at `:17-18`; doubling at `:84`; reset to the
minimum after a successful connect at `:63`).

#### 5.1.4 Shared config: `…/config/Secrets.java`

`Secrets.server(bindAddresses)` (`:18`) refuses to start if the server listens on a
non-loopback address while using the built-in development secret or one shorter than 16
characters. `Secrets.matches` (`:31`) compares with `MessageDigest.isEqual`, which is
**constant time**, so an attacker cannot learn the secret from how long the comparison took.

---

### 5.2 Server 1: matches and results

Files in `server1/…/server1/`: `Server1Main`, `Server1`, `Scheduler`, `Database`,
`LeagueRepository`, `football/FootballDataMatchSource`, `mock/MockMatchSource`.

#### 5.2.1 The scheduler: `Scheduler.java`

Constants at `:22-26`: matches at 08:00, results at 01:00, deadline 06:00, results retry 30 min,
matches retry 5 min. `tick()` (`:42`) runs every 20 s (`SCHEDULE_SECONDS`, started in
`Server1.startSchedule`, `Server1.java:86`) and is written so it can be called at *any* moment,
including right after a restart.

```java
synchronized void tick() {
    ZonedDateTime now = ZonedDateTime.ofInstant(clock.instant(), Server1.ZONE);
    if (closeOldDays(now)) {      // step 1: finish yesterday first
        fetchToday(now);          // step 2: only then open today
    }
}
```

- `closeOldDays` (`:54`): while the oldest unfinished day is earlier than today, wait until
  01:00 the next morning, then try to fetch results. If every match is settled, send and close.
  If not, retry in 30 minutes. From 06:00 (`last = true`) send what is known and **void** the
  rest.
- `fetchToday` (`:82`): once it is 08:00 or later and the `MATCHES` job for today is not already
  `DONE` in `job_log`, fetch. On failure retry in 5 minutes.
- Because step 1 must finish before step 2, a day is never opened while the previous one still
  waits for results.

**Say:** the schedule is *state-based*, not just a timer. It asks "what should be true now?"
using the clock and the `job_log` table. So if Server 1 was down at 08:00 it catches up when it
starts, and it never repeats a finished job. This is covered by `ScheduleTest` with a fake clock.

#### 5.2.2 Publishing and the outbox: `Server1.java`, `Database.java`

`publish` (`Server1.java:116`):

1. Fetch matches from the source (`MatchSource` interface: real or mock).
2. Make a `MatchDay` with id `YYYY-MM-DD-<8 random chars>`.
3. For each registered league, build a `MatchesPacket` with only that league's competitions
   (`matchesFor`, `:196`; `addMatchesPacket`, `:202`). A league with no matches gets no packet.
4. `database.saveDay(day, packets)` (`Database.java:44`): **one transaction** saves the match
   day, inserts the packets into the `outbox` table and logs the job as `DONE`.

`close` (`Server1.java:157`) does the same for results: one `ResultsPacket` per league; any match
with no result becomes `MatchResult.voided`. `Database.closeDay` (`:57`) queues them, marks
`results_sent`, logs the job, again in one transaction.

**Delivery** (`deliver`, `Server1.java:246`): scheduled every **500 ms** (`start`, `:80-84`).

```java
while ((connection = server2) != null && !connection.isClosed()
        && (next = database.nextPacket()) != null) {
    connection.sendPacket(next.type(), next.packetId(), ..., ACK_TIMEOUT_MS);
    database.removePacket(next.id());   // only AFTER the ACK came back
}
```

**Say:** this is the **outbox pattern**. The packet and the fact that "this day is done" are
saved atomically. The packet is deleted only after Server 2 acknowledged it. If Server 2 is down
the packets simply wait in PostgreSQL. A crash at any point either repeats a send (harmless, see
idempotency) or loses nothing.

What Server 1 accepts (`handle`, `Server1.java:261`): the first message must be `SERVER2_HELLO`
with the shared secret (`Secrets.matches`, `:263`); anything else gets `UNAUTHORIZED`. Then
`ADD_LEAGUE`, `REMOVE_LEAGUE` and `SEND_TODAY`.

`SEND_TODAY` (`sendToday`, `:217`) is for a league created *during* the day: it gets the open
day's matches immediately. If the new league follows a competition nobody followed that
morning, that competition is fetched now.

#### 5.2.3 The real API client: `football/FootballDataMatchSource.java`

| Method | Line | What it does |
|---|---|---|
| `fetchMatches` | `:54` | One request per competition: `competitions/{code}/matches?dateFrom&dateTo` |
| (time zones) | `:61-62`, `:73` | The API filters by **UTC** date, so it asks for the day before and after, then keeps only matches whose kickoff falls on the target date **in Europe/Skopje**. Cancelled and postponed matches are skipped |
| failures | `:63-66` | If one competition fails (e.g. 403 not in your plan) it is skipped, and the others still publish. It only throws if *all* fail |
| `fetchResults` | `:93` | Fetches the competitions and date range of the open day, matches results by id; a match moved to another date is fetched individually (`:122`) |
| `result` | `:133` | Status → result. `POSTPONED/CANCELLED/SUSPENDED` → voided. `FINISHED/AWARDED` → score. Anything else → `null` = not settled yet |
| 90-minute rule | `:140-141` | If `score.duration` is not `REGULAR` (extra time or penalties), use `regularTime` instead of `fullTime` |
| `get` | `:182` | Adds the `X-Auth-Token` header and **respects rate limits**: reads `X-RequestsAvailable` and `X-RequestCounter-Reset`, treats HTTP 429 as "wait", sleeps up to 65 s |
| `check` | `:154` | What `scripts/check-api.sh` runs: OK or FAILED per competition |

Match ids get the prefix `fd-` (e.g. `fd-441822`) so real and mock ids cannot be mixed up.

`MockMatchSource` invents 2 matches per competition from real club names, kicking off a few
minutes after you type `matches`, with random low-scoring results. It exists so the whole
system can be demonstrated without waiting for real football.

#### 5.2.4 The console: `Server1Main.java`

After starting, Server 1 reads commands from the terminal (`:77`): `matches` (`:84`) publishes
today now, `results` publishes real or random results, `results 2:1 0:0 x 1:3` (`results()`,
`:104`) publishes **scores you type** (one per match in `list` order; `x` = postponed), `list`
shows the open day, `quit` stops. This is how you control the demo. The same console works with
real *and* mock data.

---

### 5.3 Server 2: gateway and orchestrator

Files in `server2/…/server2/`: `Server2Main`, `Server2`, `AccountService`, `LeagueRepository`,
`DeliveryService`, `LeagueLauncher` (interface), `ProcessLeagueLauncher`,
`KubernetesLeagueLauncher`, `ThinDockerfile`, `Sql`.

#### 5.3.1 The message handler: `Server2.handle` (`:195`)

This one method is Server 2's front door. Show it.

```java
switch (message.type) {
    case REGISTER:     return logIn(connection, accounts.register(...));
    case LOGIN:        return logIn(connection, accounts.login(...));
    case AUTH:         ... accounts.authenticate(token) ... logIn(...)
    case LEAGUE_HELLO: return leagueHello(connection, ...);   // a league server, not an app
    case VALIDATE_TOKEN: return validateToken(connection, ...);
}
if (!(connection.attachment() instanceof ClientSession session))
    throw new ServiceException(ErrorCode.UNAUTHORIZED, "Not logged in");
// ... after this point the user is known: LOGOUT, CREATE_LEAGUE, JOIN_LEAGUE, MY_LEAGUES, ...
```

**Say:** the first message decides who is on the connection and stores it in the connection's
*attachment*: `ClientSession` for an app (`logIn`, `:322`), `LeagueLink` for a league server
(`leagueHello`, `:418`). Everything after the first switch requires a `ClientSession`, so an
unauthenticated peer can do nothing except log in or say hello with the right credentials.

#### 5.3.2 Accounts: `AccountService.java`

| Method | Line | Key points |
|---|---|---|
| `register` | `:39` | Validates username `[A-Za-z0-9_]{3,20}`, plausible email, password 6+ chars and ≤72 UTF-8 bytes (BCrypt's limit). Hashes with BCrypt cost 11 (`:110`). A unique-violation from PostgreSQL becomes `USERNAME_TAKEN` or `EMAIL_TAKEN` (`:58-60`), so there is no check-then-insert race |
| `login` | `:66` | Case-insensitive username. For an **unknown user it still runs BCrypt against a dummy hash** (`:75-77`, `dummyHash` at `:33`) so "no such user" and "wrong password" take the same time and look identical |
| `newSession` | `:101` | 32 random bytes from `SecureRandom`, URL-safe Base64. **Only the SHA-256 of the token is stored** (`sha256`, `:114`), expiry 30 days |
| `authenticate` | `:85` | Hashes the presented token, looks it up, checks `expires_at > now()` |
| `logout` | `:97` | Deletes the session row |

**Say:** if the database leaked, the attacker gets BCrypt hashes and token *hashes*, neither of
which can be used directly to log in.

#### 5.3.3 Creating a league: `createLeague` (`Server2.java:327`)

This is the flagship flow. Walk through it in the code:

1. **Validate** (`:329-337`): name 3-40 chars, no control characters, whitespace collapsed; at
   least one known competition.
2. **Reserve** (`:341-345`) under a lock (`allocation`): generate a 6-char join code
   (`newJoinCode`, `:490`), find a free port (`freePort`, `:498`; also asks the launcher if the
   port is really free), make a random league token, and insert the league as `CREATING` with the
   creator as admin and first member. A `CompletableFuture` called `ready` is stored in the
   `starting` map.
3. **Register with Server 1**: `ADD_LEAGUE` (`:348`).
4. **Launch the league server**: `launcher.create(spec(league))` (`:350`).
5. **Wait** (`awaitReady`, `:372`) until that new server connects and says hello. It fails early if the
   process/deployment disappears, or after the timeout (30 s process, 150 s Kubernetes).
   The wait ends because `leagueHello` completes the `ready` future (`:429-432`).
6. **`SEND_TODAY`** to Server 1 (`:352`): the league gets today's matches if a day is open.
7. **`ACTIVE`** (`:353`) and return the `LeagueInfo` with host, port and join code.

If **any** step throws, the `finally` block (`:358-368`) marks the league `DELETING` and runs
`tearDown`, and the user gets `CREATION_FAILED`. So a half-created league never lingers.

#### 5.3.4 League status machine

```
 insert -> CREATING --(hello + SEND_TODAY)--> ACTIVE
              |                                  |
              | failure / restart while          | admin deletes
              v creating                         v
           DELETING <----------------------------+
              | tearDown: remove deployment+volume, tell Server 1, delete row
              v
            gone      (if a step fails it stays DELETING and is retried every 30 s)
```

`tearDown` is at `:183`; it holds the `lifecycle` lock so restart and teardown never overlap.

#### 5.3.5 The reconcile loop: `Server2.reconcile` (`:153`)

Started in `start()` (`:137-150`). Every 30 s:

- For each league in `DELETING`: `tearDown` again (finish half-done deletions).
- For each `ACTIVE` league: if `launcher.isRunning(id)` is false, `restart` it.

At startup, any league stuck in `CREATING` is discarded and every `ACTIVE` league is restarted
(`:140-147`). **Say:** the desired state is in PostgreSQL; the loop makes reality match it. This
is the same idea as a Kubernetes controller: *reconciliation*.

#### 5.3.6 Joining and admin rules

- `join` (`:389`): look up the active league by code (uppercased, trimmed); `UNKNOWN_CODE`,
  `ALREADY_MEMBER`, `ALREADY_REQUESTED` as appropriate; `addJoinRequest`; push
  `JOIN_REQUESTS_CHANGED` to the admin. A *partial unique index* in the database allows only one
  pending request per user per league.
- `decide` (`:405`) calls `LeagueRepository.decide` (`LeagueRepository.java:180`), one SQL
  `UPDATE ... RETURNING` that only succeeds if the request is `PENDING` **and** the caller is
  this league's admin. If accepted, the user is inserted into `league_members`, then Server 2
  **queues a `MEMBERS` packet** for the league server (`enqueue`, `:410`) and wakes delivery.
- `removeMember` (`LeagueRepository.java:80`): in **one transaction** it checks permissions
  (only admin removes others; admin can't leave: `ADMIN_CANNOT_LEAVE`), deletes the membership
  and inserts a `MEMBER_REMOVED` packet into `delivery_queue`. Either both happen or neither.
- `transferAdmin` (`:64`): target must be a member.
- All permission checks are on the **server**, in SQL/transactions, not just hidden buttons in the
  app.

#### 5.3.7 Reliable relay to leagues: `handleServer1` and `DeliveryService`

`handleServer1` (`Server2.java:449`) receives Server 1's packets: validates, drops packets for
unknown leagues, then **`leagues.enqueue(...)` stores it in `delivery_queue`** (`:459`, with
`ON CONFLICT (packet_id) DO NOTHING`, so duplicates are ignored). Only after it returns
normally does `Connection` send the `ACK` to Server 1. So Server 1 deletes its copy only once
Server 2 holds a durable one.

`DeliveryService.java`:

- `connected` (`:41`) is called when a league says hello: creates a `Link` with **its own
  single-thread worker** that runs `drain` every 3 s.
- `wake` (`:55`) is called right after queueing, so delivery doesn't wait for the 3 s tick.
- `drain` (`:66`): loop: take the oldest packet for this league, `sendPacket` and wait for ACK
  (10 s), then delete it. On failure just log; the next tick retries.

**Say:** one worker per league means one league's packets stay in order and a slow or dead league
never delays the others. A league that is down just accumulates packets; they flow when it says
hello again.

#### 5.3.8 Global chat: `sendGlobal` (`Server2.java:299`)

Validates with `ChatRules` (≤1000 chars, id ≤64), **builds the message itself** using the
server's view of sender name and time (a client cannot forge them), replies to the sender, and
broadcasts a `GLOBAL_MESSAGE` push on a **dedicated single thread** (`broadcaster`, `:110`) so a
slow client can't delay anyone's reply. Nothing is stored.

#### 5.3.9 League launchers

`LeagueLauncher` is an interface: `create`, `restart`, `isRunning`, `isPortFree`, `remove`,
`shutdown`. Chosen by `LAUNCHER=process|kubernetes`.

- **`ProcessLeagueLauncher`** (development): runs `java ... LeagueServerMain` as a child process
  per league, configuration in environment variables, data in `data/leagues/league-<id>/`,
  ports 32000-32099, and `PARENT_PID` so the child dies with Server 2.
- **`KubernetesLeagueLauncher`** (production-style), key methods:

| Method | Line | Does |
|---|---|---|
| `create` | `:82` | `remove` first, wait for the old volume claim to be gone, `restart`, then **wait until the deployment has 1 ready replica**, then a short routing delay |
| `restart` | `:98` | `buildAndPush` the thin image, create the PVC if missing, then **apply** Secret, Deployment, Service (server-side apply, so restart = re-apply) |
| `isRunning` | `:110` | Deployment and Service both exist (Kubernetes restarts crashing pods itself) |
| `isPortFree` | `:118` | No Service in the cluster already uses that NodePort |
| `remove` | `:126` | Deletes service, deployment, secret, PVC, and the image |
| `buildAndPush` | `:152` | Writes the thin Dockerfile, builds with docker-java, pushes to the local registry |
| `claim` | `:187` | PVC `league-<id>`, ReadWriteOnce, 100Mi, mounted at `/data` |
| `secret` | `:197` | Kubernetes Secret holding `LEAGUE_TOKEN` |
| `deployment` | `:204` | 1 replica, **`Recreate` strategy** (`:212`), no service-account token, `fsGroup`, env vars, TCP readiness and liveness probes, memory request 96Mi / limit 256Mi |
| `service` | `:253` | **NodePort**, with node port **equal to the league's port** (so the phone just connects to `host:port`) |

**Why `Recreate`?** With the default rolling update two pods could briefly run and open the
*same H2 file*, which corrupts it. `Recreate` stops the old pod before starting the new one.

**The thin Dockerfile** (`ThinDockerfile.java`) is 5 lines on top of a shared base image:

```dockerfile
FROM <shared base image>
ENV LEAGUE_ID=7
ENV LEAGUE_NAME="Friends League"
ENV FOOTBALL_LEAGUES="CL,PL"
VOLUME /data
CMD ["java", "-jar", "/app/league-server.jar"]
```

The league name is user input, so `quote()` escapes `\`, `"` and `$` and rejects control
characters; a malicious name cannot inject Docker instructions (`ThinDockerfileTest`). The heavy
layers (JRE and jar) are in the shared base image `deploy/league-base/Dockerfile`, so a new
league adds only a few bytes.

---

### 5.4 The league server

Files in `league-server/…/league/`: `LeagueServerMain`, `LeagueServer`, `LeagueStore`,
`ScoringRule`, `Ranking`, `AchievementRules`.

#### 5.4.1 Startup and the two handlers: `LeagueServer.java`

`LeagueServerMain` reads everything from environment variables. `LeagueServer` has **two
handlers**: `handleServer2` (`:77`, packets from Server 2) and `handleClient` (`:111`, requests
from apps).

- `start` (`:61`) opens the listen port and starts a `PersistentConnection` to Server 2.
- `sayHello` (`:70`): after every (re)connect it sends `LEAGUE_HELLO {leagueId, token}`; Server 2
  verifies the token (constant time) and replies with the **current member list**, which is saved.
  That is how Server 2 learns this league is online and how a restarted league recovers members.

#### 5.4.2 Exactly-once-in-effect: `LeagueStore.markProcessed` (`:435`)

```java
private boolean markProcessed(String packetId) {
    // SELECT 1 FROM processed_packets WHERE packet_id = ?  -> already seen? return false
    // INSERT INTO processed_packets (packet_id) VALUES (?)  -> first time; return true
}
```

Every packet-applying method (`applyMatches` `:99`, `applyResults` `:127`, `removeMember`
`:344`) wraps its work in a transaction (`transaction`, `:464`) that **starts with
`markProcessed`**. If it returns false the packet was already applied: do nothing, but still
return normally, so the ACK is sent and the sender stops retrying.

**Say:** delivery is *at-least-once* (a lost ACK causes a resend), applying is *idempotent*, so
the effect is *exactly-once*. Because the packet id is recorded **in the same transaction** as the
change, a crash can't leave "applied but not recorded" or the reverse.

#### 5.4.3 New day: `applyMatches` (`:99`)

Skips if duplicate, empty, or the same day id is already open. Otherwise: delete old
predictions, matches, day; insert the new day with
`lockAt = min(kickoffMillis)` (`:111`), insert the matches. A league holds **only one match day
at a time**. After success `LeagueServer` pushes `DAY_CHANGED` (`:87`) so phones reload.

#### 5.4.4 Saving predictions: `savePredictions` (`:184`)

One transaction. Refused with:

- `LOCKED` if the day id isn't the current day, it's already scored, or **`now >= day.lockAt()`**
  (`:188`). `now` is the **server's** clock (`clock.millis()` passed in from `LeagueServer:123`).
- `NOT_MEMBER` (`:191`).
- `INVALID_PREDICTION` for an unknown match id or goals outside 0..99 (`:199-201`).

Saving again before the lock overwrites (`MERGE INTO ... KEY (user_id, match_id)`, `:203`). The
first successful save awards **First Steps** (`:207`). All-or-nothing: one bad score and nothing
is saved.

#### 5.4.5 What the app sees: `dayFor` (`:213`)

Returns the matches by kickoff, **the player's own** predictions, `lockAtMillis` **and the
server's current time** (`serverTimeMillis`, `:215`), flags `locked` and `scored`, and:

```java
} else if (view.locked) {            // :255
    ... item.others.add(other);       // other players' predictions
}
```

**Other players' predictions are only included once the day is locked**, so nobody can copy.
This is done on the server; a modified app could not ask for them early.

#### 5.4.6 Scoring: `applyResults` and `settle`

`applyResults` (`:127`), one transaction:

1. `markProcessed`; reject if no current day, already scored, or wrong day id.
2. Write each match's result; a match with no result becomes `MatchResult.voided` (`:142`).
3. If at least one match was played, `settle(day, played)` (`:150-152`). **A day where every
   match was voided changes nothing.**
4. `DELETE FROM predictions`; `UPDATE match_day SET scored = TRUE`.

`settle` (`:160`): for each member compute per-match points (`pointsFor`, `:285`, which calls
`ScoringRule.points`; `null` if they didn't predict), run `AchievementRules.settle`, write new
totals and streaks, `award` new achievements. Then `LeagueServer` pushes `DAY_CHANGED` and
`LEADERBOARD_CHANGED` (`:94-95`).

**`ScoringRule.points`** (`ScoringRule.java:14`), the whole rule in 3 lines:

```java
if (predictedHome == home && predictedAway == away) return EXACT;     // 3
boolean sameOutcome = Integer.signum(predictedHome - predictedAway)
                    == Integer.signum(home - away);
return sameOutcome ? OUTCOME : 0;                                      // 1 or 0
```

`signum` gives -1 (away win), 0 (draw), +1 (home win), so equal signum = same outcome. Examples:
predict 3:1, actual 2:1 → 1; predict 2:2, actual 1:1 → 1; predict 1:1, actual 1:1 → 3;
predict 1:0, actual 0:1 → 0.

**`Ranking.rank`** (`Ranking.java:22`): sort by points desc, then exact scores desc, then username
(case-insensitive). Players equal on **both** share a rank (1, 2, 2, 4): the loop at `:26-30`
copies the rank of the entry above when points and exact scores are equal.

#### 5.4.7 Achievements: `AchievementRules.settle` (`:54`)

Takes the players' running totals and each player's per-match points for the day (`null` = no
prediction) and returns which achievement codes' conditions hold. Constants at `:38-42`. Key
logic:

| Achievement | Condition | Where |
|---|---|---|
| First Steps | First successful prediction save | `LeagueStore.savePredictions:207` |
| Bullseye / Sharpshooter / Oracle | 1 / 5 / 25 total exact scores | `:89-91` |
| Hat-trick | 3+ exact scores on one matchday | `:92` |
| Perfect Day | ≥3 matches in the day and every one scored ≥1 | `:65`, `:73`, `:93` |
| On Fire / Unstoppable | 5 / 10 matches in a row with ≥1 point | `:72-80` |
| Regular | Predicted on 7 matchdays in a row | `:85`, `:94` |
| Veteran | 50 predictions made | `:95` |
| Century | 100 points | `:96` |
| Day Winner | Best score of the day, best >0, ≥2 players took part, ties all win | `:98-103` |
| Climber | Up 3+ places after one matchday (rank before vs after) | `:104` |
| Top of the Table | Rank 1 after ≥3 settled matchdays **and ≥1 point** | `:106-107` |

Edge-case rules chosen: a match you **didn't predict** breaks a streak; a matchday with **no
predictions** breaks the Regular run; **voided matches are ignored**; achievements are never lost
and keep the **first date** (`LeagueStore.award`, `:315`, inserts only `WHERE NOT EXISTS`). The
"≥1 point" on Top of the Table was a rule added during implementation (otherwise everybody is a
shared number one at 0 points).

#### 5.4.8 Authentication of apps: `LeagueServer.authenticate` (`:159`)

The league server has **no user table**. When an app sends `AUTH {token}` the league server asks
**Server 2** `VALIDATE_TOKEN {leagueId, token}`. Server 2 (`validateToken`, `Server2.java:436`)
checks the connection really is *that league's* link, the token is a valid session, **and the
user is a member of this league**. The answer (the `Member`) is stored in the app connection's
attachment. If Server 2 is unreachable the app gets `UPSTREAM_UNAVAILABLE` (consequence: a *new*
login to a league needs Server 2 up; already-authenticated connections keep working).

#### 5.4.9 Chat on the league server

- `outgoing` (`:179`) builds the message from the **server's** knowledge of sender and time.
- **League chat** `SEND_LEAGUE`: `push(0, LEAGUE_MESSAGE, chat)` to every connected member
  (`push`, `:190`; user id 0 means everybody). Not stored.
- **Private chat** `SEND_PRIVATE`: refuse sending to yourself; `store.holdMessage` (`:360`)
  requires both people to be members, caps 500 held messages per sender-to-recipient pair, and
  inserts only if that (sender, id) isn't there already (so a retry is harmless); then push to the
  recipient if online.
- `PENDING_PRIVATE` → `heldFor` (`:380`, pages of 100). `PRIVATE_ACK` → `delivered` (`:393`) deletes
  them.

**Say:** the server is a **mailbox, not an archive**: it holds a private message only until the
recipient's phone confirms it has stored it in Room, then deletes it.

#### 5.4.10 Kick/leave: `removeMember` (`LeagueStore.java:344`)

On `MEMBER_REMOVED` the league server deletes that member's predictions, achievements, private
messages and member row in one transaction, then **disconnects their connections**
(`LeagueServer.disconnect`, `:198`) and pushes `LEADERBOARD_CHANGED`.

---

### 5.5 The Android app

Package `com.matchpredict.app` in `client-android/src/main/java/`. minSdk 26, compile/target 37.

#### 5.5.1 Layers

```
 Activities / Fragments (ui/)           screens; observe LiveData, show text and buttons
         |
 ViewModels (MainViewModel, SubmitViewModel)   what is on screen; survive rotation
         |
 Repository (data/)                     ALL server talking; owns the connections
         |              |
 common.Connection     Room (ChatDatabase) + TokenStore
```

The build bakes the server address in: `client-android/build.gradle:17-21`
(`-PserverHost=...`, default `10.0.2.2`, the emulator's name for the host PC). Debug builds also
have a **"Server address (testing)"** field on the login screen (`LoginActivity.java:30`, `:57`). The
app remembers that address, also after a new build is installed, and uses it instead of the built-in one.

Screens in `ui/`:

| Screen | Does |
|---|---|
| `LoginActivity`, `RegisterActivity` | Forms using `SubmitViewModel` (busy state, error text) |
| `MainActivity` | Shell with 4-tab bottom navigation (Leaderboard is the default) |
| `LeaderboardFragment` | League dropdown; **Standings** and **Achievements** sub-tabs |
| `PredictFragment` | Today's matches, score inputs, **countdown to lock**, Save |
| `LeagueFragment` | Your leagues (join code for ones you admin), Join field, pending requests, Create league, Log out |
| `CreateLeagueActivity` | Name + competition checkboxes |
| `LeagueDetailsActivity` | Members; admin can kick / make admin / delete; everyone can leave |
| `ChatFragment`, `ConversationActivity` | Chat list (global, league, private) and one conversation |
| `LeaguePicker` | The shared league dropdown |
| `Texts`, `AchievementTexts` | Map error / competition / achievement codes to `strings.xml` |

#### 5.5.2 `Repository`: the one place that talks to servers (`data/Repository.java`)

| Piece | Line | Key point |
|---|---|---|
| `run(task, callback)` | `:112` | Runs a blocking call on a thread pool and posts the result back on the **main thread**. On `UNAUTHORIZED` it wipes the session and flips `loggedOut` so the UI returns to login |
| `startSession` | `:158` | For REGISTER/LOGIN: opens a connection to Server 2, sends the request, saves the token (`tokens.save`, `:166`) |
| Server 2 calls | `:198-248` | Thin wrappers: `myLeagues`, `createLeague` (timeout **200 s**, `:68`), `join`, `decide`, `kick`, ... |
| League calls | `:252-265` | `day`, `savePredictions`, `leaderboard`, `achievements` go to `league(leagueInfo)` = the league server's own connection |
| `server2()` / `league()` | `:377` / `:388` | Return the open connection, or **transparently open a new one** if closed |
| `authenticated` | `:408` | Opens a connection and sends `AUTH {token}`; both Server 2 and a league server answer with who the token belongs to |
| `keepConnected` | `:272` | Keeps connections to **all** the user's leagues open (so live chat and pushes arrive) and closes ones for leagues the user left |
| `pushHandler` | `:440` | Server pushes: `GLOBAL_MESSAGE`/`LEAGUE_MESSAGE` → save to Room; `PRIVATE_MESSAGE` → save then `PRIVATE_ACK`; anything else → `changed()` |
| `changed()` | `:460` | Bumps a `LiveData<Long>` "tick" on the main thread. Screens observe it and **reload** |
| `fetchHeld` | `:361` | On every league connect: loop `PENDING_PRIVATE`, store, `PRIVATE_ACK`, until empty |
| `send` | `:328` | Client generates a UUID per message; on retry the **same id** is reused, so the servers de-duplicate |

**Say:** the app never polls. When something changes the server **pushes** a short notification;
the app answers by reloading what it shows. That is the payoff of choosing TCP over HTTP.

#### 5.5.3 Loading screens: `MainViewModel.refresh` (`ui/MainViewModel.java:102`)

1. Load pending join requests and my leagues (from Server 2).
2. `keepConnected(leagues)`.
3. Pick the selected league (or the first) and load **its leaderboard, achievements and day from
   that league server** (`:114-122`).

A **generation counter** (`++generation`, `:109`; checked in `load`, `:137`) discards replies from
older refreshes, so a slow old answer can't overwrite newer data. On failure (`:141-147`) it
shows an error banner and **retries every 5 s while the app is visible**.

#### 5.5.4 Predict screen: `ui/PredictFragment.java`

- `render` (`:76`): builds a **fingerprint** of the day (without the changing server time) and
  rebuilds the rows only if it differs (`:84-91`), because rebuilding closes the keyboard. Save is
  hidden when `view.locked`.
- `save` (`:183`): reads the inputs, refuses half-filled rows (`fill_both`), builds a
  `SavePredictionsRequest`, calls `savePredictions` through `Repository.run`, then shows the
  fresh `DayView` the server returns.
- **Countdown** `startCountdown` (`:229`):

```java
// Count down by the server's clock, whatever the phone's clock says.
long end = SystemClock.elapsedRealtime() + view.lockAtMillis - view.serverTimeMillis;
```

The server sends *both* the lock time and its own current time. The phone counts the **difference**
using a monotonic clock, so a wrong phone clock can't make the countdown lie. When it reaches
zero it calls `model.refresh()`, which loads the locked view (including others' predictions).

#### 5.5.5 Session security: `data/TokenStore.java`

`save` (`:33`) encrypts the token with **AES-GCM**; the key is created inside the **Android
Keystore** (`key()`, `:85`) and never leaves it. Only ciphertext and the IV go into
SharedPreferences. `token()` (`:51`) decrypts; on failure it clears the session. The token is
the same one used for Server 2 and every league server.

#### 5.5.6 Chat storage: Room

`ChatDatabase`, `ChatDao`, `StoredMessage`. Primary key `(owner, chat, fromUserId, id)` with
**insert-ignore**, so receiving the same message twice stores it once. `owner` separates different
accounts' histories on the same phone. `ChatKey` identifies a chat: `G` global, `L<leagueId>`
league, `P<leagueId>:<peerId>` private. `LiveData` queries make the chat list update itself.

---

## 6. End-to-end flows tied to the code

### 6.1 Register and log in

`LoginActivity` → `Repository.login/register` (`:140-146`) → `startSession` (`:158`) →
`Server2.handle` `LOGIN`/`REGISTER` (`:197-200`) → `AccountService` (`:39`, `:66`) → session row
(hash only) → `Session {token, userId, username}` → `TokenStore.save` (encrypted). Next launch:
`AUTH {token}` (`Server2.java:201`).

### 6.2 Create a league

App `CREATE_LEAGUE` → `Server2.createLeague` (`:327`): validate → insert `CREATING` → Server 1
`ADD_LEAGUE` → `launcher.create` → new league server boots, opens H2, connects → `LEAGUE_HELLO`
→ `leagueHello` completes `ready` → Server 1 `SEND_TODAY` → `ACTIVE` → app gets `LeagueInfo`
with `host`, `port` and join code. (Section 5.3.3.)

### 6.3 Join and approve

`JOIN_LEAGUE` → `Server2.join` (`:389`) stores a pending request and **pushes
`JOIN_REQUESTS_CHANGED`** to the admin → the admin's app reloads and shows it →
`DECIDE_REQUEST` → `LeagueRepository.decide` (one SQL, admin-only) → `MEMBERS` packet queued →
`DeliveryService` delivers → league server `saveMembers` (`LeagueStore:88`) → the new member's app
receives `LEAGUES_CHANGED` and sees the league → opens a connection to the league server → `AUTH`
→ league server asks Server 2 `VALIDATE_TOKEN` → member confirmed.

### 6.4 One full match day (the heart of the system)

| Time | What happens | Code |
|---|---|---|
| 08:00 | `Scheduler.fetchToday` → `Server1.fetchScheduledDay` → `publish` | `Scheduler:82`, `Server1:108`, `:116` |
| 08:00 | One transaction: match day + `MATCHES` packets into `outbox` + job `DONE` | `Database.saveDay:44` |
| ~08:00 | `deliver` sends oldest packet; Server 2 `handleServer1` stores it in `delivery_queue`, then ACKs | `Server1:246`, `Server2:449` |
| ~08:00 | `DeliveryService.drain` sends to the league server; league `applyMatches` in one transaction with `markProcessed`; `DAY_CHANGED` pushed | `DeliveryService:66`, `LeagueStore:99`, `LeagueServer:87` |
| Phone | Receives `DAY_CHANGED` → `changed()` → `MainViewModel.refresh` → `GET_DAY` → matches shown | `Repository:440`, `MainViewModel:102` |
| Before first kickoff | Player saves predictions (can overwrite) | `LeagueStore.savePredictions:184` |
| First kickoff | **Locked**: saves refused (`LOCKED`), others' predictions visible | `:188`, `dayFor:255` |
| Next day 01:00 | `closeOldDays` → `sendResults` (retry every 30 min, void at 06:00) | `Scheduler:54`, `Server1:148` |
| Then | `RESULTS` packet along the same path; league `applyResults`: score, achievements, clear predictions, `DAY_CHANGED` + `LEADERBOARD_CHANGED` | `LeagueStore:127`, `:160` |

### 6.5 A private message to an offline friend

A `SEND_PRIVATE` → league server `holdMessage` (stored) and push (nobody online) → A's phone saves
its own copy in Room. Later B connects → `fetchHeld` (`Repository:361`) → `PENDING_PRIVATE` →
`receivePrivate` stores in Room **first** and only then sends `PRIVATE_ACK` (`:347-358`) → server
deletes its copy.

### 6.6 Kick a member

`KICK_MEMBER` → `LeagueRepository.removeMember` (one transaction: permission checks, delete row,
queue `MEMBER_REMOVED`) → `LEAGUES_CHANGED` pushes → packet delivered → league server wipes that
member's data, closes their connections, pushes `LEADERBOARD_CHANGED`.

---

## 7. Reliability and security in one place

### 7.1 How nothing gets lost

| Failure | Mechanism |
|---|---|
| Server 2 down when Server 1 has data | Packets wait in Server 1's `outbox` (PostgreSQL); `PersistentConnection` reconnects; delivery resumes |
| A league server down when data arrives | Server 2's `delivery_queue` keeps it; per-league worker retries every 3 s; drains after the league's next hello |
| ACK lost, packet re-sent | `packetId` recorded in `processed_packets` in the same transaction → repeat is a no-op |
| Server 1 crashes mid-job | Day, packets and job-log entry are one transaction; the scheduler re-checks `job_log` on start |
| Order of packets | Queues ordered by id; one worker per league |
| League creation half-done | `CREATING` is rolled back to `DELETING` (also at startup) |
| Deletion half-done | `DELETING` retried by reconcile every 30 s |
| League pod/process vanishes | Reconcile restarts it from the database record (same port, token, volume) |
| League server restarts | H2 written through (`WRITE_DELAY=0`, `LeagueStore:62`) or on a persistent volume; it re-sends hello and gets members back |
| Chat message sent twice (retry) | Client-generated ids; servers and Room ignore duplicates |
| App loses connection | Next call reopens it; `changes()` tick reloads; main view retries every 5 s |

### 7.2 Security

Exists: BCrypt passwords; hashed session tokens (30 days, deleted on logout); AES-GCM token
encryption in the Android Keystore on the phone; shared secret Server 1 ↔ Server 2 and a
per-league token League ↔ Server 2 (constant-time compare, refuses weak secrets on non-local
addresses); authorization checked on the server (admin-only actions, league server accepts only
members, removed members are disconnected); predictions hidden until lock; server-stamped chat
sender and time; input validation (usernames, emails, league names, chat length, goals 0-99,
frame size); Dockerfile-safe quoting; Kubernetes pods with unprivileged user and no
service-account token.

Does **not** exist (by decision): **TLS**, rate limiting, brute-force protection, push
notifications. Say it first, before you are asked (section 10).

---

## 8. The demo: real phone, real football data

### 8.1 What you decided and what to know first

You will use a **real phone** and **real data** from football-data.org. Three facts shape the plan:

1. **The app works on the real phone over the phone's own hotspot.** Put a SIM card in the phone, turn
   on its hotspot and connect the PC to it, with the servers on the two VMs
   (`docs/VM_TEST_GUIDE.md`). On a different Wi-Fi hotspot the phone could not reach VM-B, so do not
   rely on the network at the venue.
2. **Have the USB cable method ready as the fallback** (8.2). It runs the servers on the PC and needs
   no network to the phone (`adb reverse` carries the ports through the cable). So far it is only
   proven with an emulator standing in for the phone, so rehearse it once on the real one.
3. **Real data has timing limits.** Real matches appear only on days that have fixtures, and the
   **lock happens at the first real kickoff**. If that is in the evening, you cannot show the lock
   happening live. See 8.4.

### 8.2 One-time preparation (not on the morning itself)

**Main setup, hotspot and VMs:** turn on the phone's hotspot, connect the PC, start both VMs and follow
`docs/VM_TEST_GUIDE.md` (section 9.1 if an address changed). On the login screen set **Server
address (testing)** to VM-B's address. For the typed `matches` / `results` commands stop the Server 1
service and run Server 1 by hand on VM-A (section 8 of that guide; leave out `MATCH_SOURCE=mock` for
real data).

**Fallback, USB cable:** the rest of this section.

On the PC, from the repo root. Open one terminal per step.

```sh
# 0. Check the API key and see what real matches exist in the next 7 days
scripts/start-db.sh                  # both PostgreSQL containers
scripts/check-api.sh                 # prints OK/FAILED per competition + match counts
```

**Expect FAILED for EL and UECL** on the free plan; that is normal (the code skips them). CL, PL,
SA (and probably PD, BL1) should say OK. The "match(es) in the next 7 days" numbers tell you
whether tomorrow has fixtures.

```sh
# 1. Server 1 with real data (a key is set, so this is real by default)
scripts/server1.sh                   # leave open; this is the console for 'matches' / 'results'

# 2. Server 2. For a USB phone, PUBLIC_HOST must be 127.0.0.1
PUBLIC_HOST=127.0.0.1 scripts/server2.sh          # leagues as local processes (simplest)
#   or, to show real Kubernetes pods:
#   scripts/k8s-up.sh && PUBLIC_HOST=127.0.0.1 scripts/server2.sh k8s

# 3. Phone: Developer options -> USB debugging ON, plug in, accept the prompt
~/Android/Sdk/platform-tools/adb devices          # must say 'device', not 'unauthorized'
scripts/phone-usb.sh                              # forwards ports, builds, installs, opens the app
```

Server 2 is ready when it prints `Server 2 listening on port 7000` and then `Connected to
Server 1`. `phone-usb.sh` forwards port 7000, the league ports 32000-32099 **and** the k3s ports
30100-30119, so both launcher modes work. If the app was used with the VMs before, change **Server
address (testing)** on the login screen to `127.0.0.1`. If a phone **and** an emulator are connected, run
`export ANDROID_SERIAL=<serial from adb devices>` first. Allow the **nearby devices** permission
if the phone asks.

> Pick process mode **or** k3s mode and stay with it. Switching with existing data needs
> `scripts/reset.sh` (deletes everything, asks for confirmation).

### 8.3 Pre-flight checklist (the morning of the presentation)

- [ ] Phone charged, SIM card in and mobile data working, hotspot on, PC connected to it
- [ ] Both VMs running; `ip -4 addr` checked on each; Server 2's log says `Connected to Server 1`
- [ ] **Server address (testing)** on the login screen is VM-B's current address
- [ ] USB fallback only: **data** cable, `adb devices` shows `device`, `scripts/start-db.sh` done and both
      servers running on the PC, then `scripts/phone-usb.sh` (again after replugging or rebooting the phone)
- [ ] Register your demo users now (e.g. `ana`), create the league, note the join code
- [ ] A second account ready (`ben`). With one phone you log out and register/login as him
- [ ] Do-not-disturb on; screen timeout long; screen mirroring (e.g. `scrcpy`) or a plan to show the phone
- [ ] These files open in tabs: `Connection.java`, `LeagueStore.java`, `Server2.java`,
      `Scheduler.java`, `Repository.java`, `ScoringRule.java`
- [ ] Terminal windows labelled: Server 1 console, Server 2 log, a free one for `kubectl`/`adb`
- [ ] `./gradlew test` output (or a screenshot) ready as proof; `docs/SYSTEM_OVERVIEW.md` diagram open
- [ ] **Server 1 needs internet** to reach football-data.org (with the hotspot, that is the phone's mobile data)

### 8.4 Real data: what actually happens, and the safe plan

How the console behaves with real data (`Server1Main`, `Server1.publishMatches`):

- `matches` fetches **today's real fixtures** for all competitions and publishes them. If there
  are none today, you get a day with 0 matches and leagues receive nothing.
- Predictions lock at the **real first kickoff**. If those matches are already over, the day is
  locked from the start; if they kick off at 20:00, predictions stay open until then.
- `results` (no arguments) fetches **real results**; they only exist after the matches finish.
- `results 2:1 0:0 ...` publishes **scores you type**, even for real matches. That makes scoring
  demoable at any time. (Say clearly that you typed them, it's a demo control.)
- If `matches` answers `A match day is already open. Publish its results first.`, type `results`
  (or `results` with scores) to close it first.
- The normal automatic path (08:00 fetch, 01:00 results) runs by itself when the server is left
  running: that is the real, hands-off behaviour. You cannot demonstrate a full cycle live; show
  `Scheduler.java` and `ScheduleTest` instead.

**Recommended plan:** use real data for what real data is good at, and have a fallback for the
rest.

1. **Real-data segment (1 min):** run `scripts/check-api.sh` on screen (OK for CL/PL/SA), type
   `matches`, then `list` to show real fixtures with real kickoff times, and show them appear in
   the app's Predict tab.
2. **Predict and score:** enter predictions as two users, then type
   `results <one score per listed match, in order>` to score. Leaderboard and achievements update.
3. **If tomorrow has no fixtures, or the lock can't be shown:** switch to mock for the lock
   moment: in the Server 1 console type `results` to close any open day, then `quit`, and restart
   as `MATCH_SOURCE=mock scripts/server1.sh`, type `matches` (kickoff in 5 minutes; use
   `KICKOFF_DELAY_MINUTES=2` to make it quick), and show the countdown reach zero. Explain it as
   "same code path, controlled kickoff time".
4. **Do not demo** without trying it first: kick/leave/transfer-admin on the phone (so far only
   covered by automated tests). The 90-minute extra-time rule on live data cannot be shown
   (only tested with imitation responses). Mention them honestly if asked.

### 8.5 Demo script (about 7 minutes)

| # | Do | Say / show in code |
|---|---|---|
| 1 | Show the architecture diagram (section 3.2) | "Four programs. Server 2 only tells the phone *where* the league server is; the phone talks to it directly." |
| 2 | Server 1 terminal: `scripts/check-api.sh` output | "Real data: football-data.org, key checked. EL/UECL aren't in the free plan; the code skips them" (`FootballDataMatchSource:63-66`) |
| 3 | Phone: register `ana` | "BCrypt hash, only the SHA-256 of the token stored" (`AccountService:39`, `:101`) |
| 4 | Create league `Friends`, tick CL + PL | "Server 2 reserves a port, registers with Server 1, starts a league server, waits for its hello" (`Server2.createLeague:327`) |
| 5 | (k3s mode) `kubectl get pods -n matchpredict` | "One pod per league, own volume" (`KubernetesLeagueLauncher.deployment:204`) |
| 6 | Show the join code; log out; register `ben`; join with the code; log back in as `ana`; accept | "Admin-only SQL decision, then a `MEMBERS` packet to the league server" (`LeagueRepository.decide:180`) |
| 7 | Server 1 console: `matches`, then `list` | "Real fixtures. One packet per league goes through the outbox to Server 2, then to the league" (`Server1.publish:116`) |
| 8 | Predict tab: enter scores as ben, Save; switch to ana, Save | "All-or-nothing transaction; refused after the lock" (`LeagueStore.savePredictions:184`) |
| 9 | Point at the countdown | "Counted by the **server's** clock, not the phone's" (`PredictFragment:229`) |
| 10 | After the lock (or in the mock fallback): show other players' predictions | "The server only includes them once locked" (`LeagueStore.dayFor:255`) |
| 11 | Console: `results 2:1 0:0 1:1 ...` (one score per match) | "3 for exact, 1 for outcome" (`ScoringRule:14`); "one transaction scores, awards achievements, clears predictions" (`LeagueStore.applyResults:127`) |
| 12 | Leaderboard → Standings, then Achievements | Rank ties (`Ranking:22`), First Steps / Bullseye with dates |
| 13 | Chat tab: global message, league message, private message to the other user | "Private messages are held on the league server until the phone confirms; history lives only on the phone in Room" |
| 14 | Gear icon: league details | "Admin powers: kick, transfer, delete, enforced on the server" |
| 15 | Close: `./gradlew test` result | "52 automated tests including a real end-to-end test with PostgreSQL; one is skipped here because it needs the Kubernetes cluster" |

### 8.6 If something breaks live

| Symptom | Likely cause | Fix |
|---|---|---|
| App says "Cannot reach the server" (hotspot) | PC left the hotspot, or VM-B's address changed | Reconnect the PC; check `ip -4 addr` on VM-B, run `scripts/vm-set-ip.sh` there, correct the address on the login screen |
| App says "Cannot reach the server" (USB) | `adb reverse` lost (cable moved, phone rebooted), or the app still has VM-B's address | Re-run `scripts/phone-usb.sh`; set the login screen's address to `127.0.0.1` |
| `adb devices` shows `unauthorized` / nothing | USB debugging prompt not accepted | Replug, accept the prompt, tick "Always allow" |
| Login works but league screens fail | League port not reachable or league server not running | USB: re-run `scripts/phone-usb.sh`. VMs: check `PUBLIC_HOST` in `config/server2.env`. Check the Server 2 log; Server 2 restarts dead leagues within 30 s |
| Create league is very slow | k3s builds an image and starts a pod | Normal (up to ~150 s limit); process mode is faster. The app waits up to 200 s |
| `matches` says a day is already open | An earlier day was never closed | Type `results` first |
| Predict tab says no matches | Real day had no fixtures, or league follows a competition with none | Use the mock fallback (8.4 step 3) |
| Server 1 console shows errors fetching | Rate limit or no internet | The code sleeps and retries; show the mock fallback |
| Everything is broken | | Show the automated tests (`./gradlew test`) and `EndToEndTest`, which runs the same flow without a phone |

---

## 9. Questions and answers

Short, speakable answers first; the code location after the arrow.

### 9.1 Big picture

**Q: Why is this a distributed system and not one app with a database?**
Because it is split into independent processes that cooperate only by messages: Server 1 (data),
Server 2 (accounts and orchestration), one server per league, and the phone. Each owns its data,
can restart independently, and can fail without losing the others' work.

**Q: Why one server per league?**
Isolation and scale: a busy or broken league cannot affect others, each has its own data volume,
port and memory limit, and it is easy to delete a league completely. The cost is more moving
parts, which is why Server 2 includes a reconcile loop. → `Server2.reconcile:153`.

**Q: Why does the phone connect to the league server directly instead of through Server 2?**
So Server 2 is not a bottleneck or single point of failure for predictions, leaderboards and
chat. Server 2 only gives out the address (`LeagueInfo.host/port`). → `Server2.info:472`.

**Q: What is the single point of failure?**
Server 1 and Server 2 as processes, yes. But data isn't lost when they're down: packets wait in
queues in PostgreSQL, league servers keep serving already-authenticated users, and pods keep
running while Server 2 is off. A *new* login to a league needs Server 2 (token validation).

**Q: How would you scale this?**
Leagues already scale horizontally (each is its own pod). The bottleneck would be Server 2: the
single handler thread per connection and the limited port range. Next steps: virtual threads,
multiple Kubernetes nodes, an Ingress instead of NodePorts, and more than one Server 2.

### 9.2 Protocol

**Q: Why raw TCP and not REST?**
We need the server to push notifications (new day, new message) to the phone without polling.
With HTTP that means polling or WebSocket. A small custom protocol gives push, many concurrent
requests on one connection, and full control. The `Transport` interface hides the wire, so it
could be swapped for WebSocket or TLS. → `common/.../net/Transport.java`.

**Q: What does a message look like on the wire?**
4 bytes of length (big-endian) then UTF-8 JSON of an `Envelope {type, requestId, packetId,
payload}`. Max 1 MiB. → `FrameCodec.java:14-37`.

**Q: Why a length prefix?**
TCP has no message boundaries. The length tells the reader exactly how many bytes make one
message (`readFully`), so messages can't merge or split.

**Q: What are request, packet and push?**
Request: expects a `RESPONSE`/`ERROR`, matched by `requestId`. Packet: must be acknowledged with
`ACK` and may be re-sent, matched by `packetId`. Push: no reply. → `Connection.java:62,73,79`.

**Q: How do you handle lost messages and duplicates?**
Important data is sent as packets. The sender stores them durably (outbox / delivery queue) and
deletes only after the ACK. If an ACK is lost the packet is re-sent; the receiver records
`packetId` in the *same transaction* as applying it, so a repeat is ignored. At-least-once
delivery plus idempotent processing = exactly-once effect. → `LeagueStore.markProcessed:435`.

**Q: How do you keep packets in order?**
Queues are read oldest-first by id, and Server 2 uses one worker thread per league. → `DeliveryService`
(`Link.worker`, `:27`).

**Q: What happens when a connection drops?**
Waiting requests fail with an error, `onClose` listeners run. Server-to-server links use
`PersistentConnection`, which reconnects with exponential backoff (0.5 s to 10 s) and repeats the
hello. The app opens a new connection on next use and reloads. → `Connection.close:107`,
`PersistentConnection.run:52`.

**Q: Why does each connection handle messages on one thread?**
Ordering and simplicity, no races. The reader is a separate thread, so a handler can wait for a
reply to its own request without deadlocking. Downside: one slow request (creating a league)
delays later requests on the same connection. → `Connection.java:41`.

**Q: How do you know who is on the other end of a connection?**
The `Connection` has an *attachment*. After a successful login/hello the server stores the
identity there; any other request without it gets `UNAUTHORIZED`. → `Server2.handle:213`.

### 9.3 Server 1 and real data

**Q: Where does the data come from?**
football-data.org API v4, via `java.net.http.HttpClient`. There is also a mock source for demos
and tests. → `FootballDataMatchSource`, `MockMatchSource`.

**Q: When is data fetched, and what if Server 1 was off at 08:00?**
Matches at 08:00 and results at 01:00 (Europe/Skopje). The scheduler is state-based: each tick
(20 s) compares the clock with the `job_log` table, so after downtime it catches up and never
repeats a finished job. → `Scheduler.tick:42`.

**Q: What if a match hasn't finished at 01:00?**
Retry every 30 minutes. At 06:00 send what's known and mark the rest **voided** (no points).
→ `Scheduler.closeOldDays:54`.

**Q: How do you stay within the API's rate limit?**
It reads `X-RequestsAvailable` and `X-RequestCounter-Reset` and treats HTTP 429 as "wait", sleeping
up to 65 s. It also only requests competitions some league actually follows. → `get:182`,
`Server1.fetchScheduledDay:108`.

**Q: How do you deal with time zones?**
The API filters by UTC date, so it requests the neighbouring days and keeps only matches whose
kickoff falls on the date in Europe/Skopje. → `FootballDataMatchSource:61-73`.

**Q: What about extra time and penalties?**
Only the 90-minute score counts. If `score.duration` isn't `REGULAR`, the code reads `regularTime`.
→ `:140-141`. *Honest note:* tested with imitation responses only, not yet on a live extra-time
match.

**Q: Why an outbox table?**
So "the day is done" and "these packets must be sent" are saved atomically. If Server 2 is down
the packets wait; if Server 1 crashes nothing is lost or sent twice in effect. → `Database.saveDay:44`.

### 9.4 Server 2

**Q: How do you store passwords and sessions?**
BCrypt (cost 11) for passwords. For sessions a random 256-bit token; the database stores only its
SHA-256, with a 30-day expiry. → `AccountService:101-114`.

**Q: Why run BCrypt for an unknown username?**
So "no such user" and "wrong password" take the same time and can't be told apart. → `:75-77`.

**Q: What happens step by step when I create a league?**
Validate, reserve code and port and insert as `CREATING`, tell Server 1, launch the league server,
wait for its hello, ask Server 1 to send today's matches, mark `ACTIVE`. Any failure rolls
everything back. → `Server2.createLeague:327`.

**Q: What is the reconcile loop?**
Every 30 s Server 2 retries unfinished deletions and restarts active leagues whose server has
vanished. The database holds the desired state; the loop makes reality match it. → `:153`.

**Q: How are admin rules enforced?**
On the server in SQL and transactions, not just by hiding buttons: only the admin decides
requests, kicks or deletes; the admin can't leave; transfer needs a member. → `LeagueRepository`
(`decide:181`, `removeMember:80`, `transferAdmin:64`).

**Q: How does the app learn about changes without polling?**
Server 2 pushes `JOIN_REQUESTS_CHANGED` / `LEAGUES_CHANGED`; the app's `pushHandler` bumps a
`LiveData` tick and screens reload. → `notifyUser:464`, `Repository.pushHandler:440`.

**Q: Why is global chat not stored?**
By design: chat history lives on the phone only, which keeps the servers simple and private.
Global and league chat are live-only; private chat is held until delivered.

### 9.5 Kubernetes and Docker

**Q: How is a league's pod created?**
Server 2 builds a thin Docker image on a shared base, pushes it to a local registry, then applies a
PersistentVolumeClaim, a Secret (token), a Deployment (1 replica) and a NodePort Service using the
fabric8 client. → `KubernetesLeagueLauncher.restart:98`.

**Q: What is a "thin" image?**
A 5-line Dockerfile on top of a shared base image containing the JRE and the league server jar;
only environment variables differ per league, so it is fast and tiny. → `ThinDockerfile`,
`deploy/league-base/Dockerfile`.

**Q: Why the `Recreate` strategy?**
Two pods must never open the same H2 database file; Recreate stops the old pod first. → `:212`.

**Q: How does the phone reach a pod?**
NodePort, with the node port equal to the league's port, so the app connects to `host:port` and
no other routing is needed. → `service:253`.

**Q: What if a pod crashes?**
Kubernetes restarts it, the data is on the PersistentVolume, the league re-sends hello and gets
its member list back. Tested by hand: a saved prediction survived a pod restart and a node
restart.

**Q: What if someone names a league to attack the Dockerfile?**
`quote()` escapes `\`, `"` and `$` and rejects control characters. → `ThinDockerfileTest`.

### 9.6 League server and game logic

**Q: How is scoring done?**
`ScoringRule.points`: exact score 3; else equal `signum(home - away)` = same outcome, 1; else 0.
→ `ScoringRule:14`.

**Q: When do predictions lock and how do you stop cheating?**
At the earliest kickoff among that league's matches. The server checks its own clock on every save
(`now >= lockAt` → `LOCKED`). Other players' predictions are only sent after the lock. → `:188`,
`:256`.

**Q: What if the phone's clock is wrong?**
The server sends both lock time and its current time; the phone counts the difference with a
monotonic clock. → `PredictFragment.startCountdown:229`.

**Q: Why are predictions deleted after scoring?**
A league only holds one match day at a time; once points are in the totals the predictions are no
longer needed. Totals, streaks and achievements persist. → `applyResults:153`.

**Q: What does "voided" mean?**
Postponed, cancelled, suspended or unsettled by the 06:00 deadline. A voided match gives no points
and doesn't break streaks; a day where all matches are voided changes nothing. → `:142-152`.

**Q: How are ties in the leaderboard handled?**
Sort by points, then exact scores, then name. Equal on both share a rank (1, 2, 2, 4). →
`Ranking.rank:22`.

**Q: Explain two achievements in code.**
*On Fire:* a streak counter per player (`:72-77`); a match with ≥1 point increments it, a missed
or unpredicted match resets it; ≥5 earns it. *Day Winner:* best day total among players who
predicted, must be >0 and ≥2 players, ties all win (`:98-103`).

**Q: Why H2 for each league and PostgreSQL for the rest?**
H2 is embedded in one file on the league's volume: no extra database process per league.
PostgreSQL suits central accounts/leagues with concurrent access. A league has one process and
little data.

**Q: How do you make scoring consistent if the process dies halfway?**
Everything in `applyResults` (results, points, streaks, achievements, delete predictions, mark
scored, record packet id) is one H2 transaction; it commits fully or not at all, and H2 is
written through (`WRITE_DELAY=0`). → `:127-157`, `:62`.

### 9.7 Android

**Q: How is the app structured?**
UI (activities/fragments) → ViewModels → `Repository` (all networking) → `common.Connection`,
Room, `TokenStore`. → section 5.5.

**Q: How many connections does the app hold?**
One to Server 2 plus one per league, kept open so pushes and chat arrive. → `keepConnected:272`.

**Q: How does the UI update when data changes?**
A push arrives → `changed()` bumps a LiveData tick → `MainViewModel.refresh` reloads. A generation
counter drops stale replies. → `Repository:460`, `MainViewModel:102-109`.

**Q: Where is the session token stored?**
Encrypted with AES-GCM; the key lives in the Android Keystore and never leaves it. → `TokenStore:33-100`.

**Q: Why Room?**
Chat history lives only on the phone (design decision). Room gives a typed SQLite layer; the
composite primary key with insert-ignore de-duplicates messages. → `StoredMessage`, `ChatDao`.

**Q: Can the same message be posted twice if sending fails and the user retries?**
No. The client makes a UUID per message and reuses it on retry; the server holds/ignores by
`(sender, id)` and Room ignores by primary key. → `Repository.send:328`, `holdMessage:373`.

**Q: How does the phone know where the servers are?**
Server 2's address is baked in at build time (`-PserverHost`); each league's address comes from
Server 2 in `LeagueInfo`. Debug builds also have a "Server address (testing)" field on login.

### 9.8 Security

**Q: What security is implemented?** → section 7.2.

**Q: What is missing?**
TLS, rate limiting, brute-force protection. Passwords, tokens and chat currently travel unencrypted,
so it must only run on trusted networks. Planned next; the `Transport` interface is where TLS
would plug in.

**Q: Can a user impersonate another?**
Chat sender and time are stamped by the server. A fake league server or fake Server 2 is refused
because of the wrong shared secret or league token. Tested in `EndToEndTest` (`impostorsAreRefused`).

**Q: Why constant-time comparison?**
A normal `equals` returns as soon as a character differs, leaking how much matched through
timing. `MessageDigest.isEqual` takes the same time either way. → `Secrets.matches:31`.

### 9.9 Testing

**Q: How is it tested?**
52 automated tests: unit (scoring, ranking, achievements, framing, schedule with a fake clock, API
parsing), integration (`LeagueStoreTest`) and end-to-end (`EndToEndTest`: real Server 1 + Server 2 +
league servers + PostgreSQL in Docker via Testcontainers). `KubernetesIT` (real pods) is opt-in.
The Android UI is tested by hand only.

**Q: What failure scenarios are tested?**
A league server down while a packet arrives, duplicate packets, failed league creation (rollback),
league created late in the day, impostors, access rules, kick/leave/transfer, chats.

---

## 10. Honest limitations, and how to say them

Say these first. It builds trust and examiners usually move on.

| Limitation | Honest wording |
|---|---|
| **No TLS** | "Traffic is not encrypted yet. It was a scoped decision for this phase; the `Transport` interface is where TLS goes." |
| **No rate limiting / brute-force protection** | "Not implemented; the next hardening step." |
| **Real phone** | "It runs on a real phone over the phone's hotspot. I also let it run a full automatic day: matches in the morning, results at night." |
| **Two-VM deployment is a test setup** | "It runs on two VirtualBox VMs and works when the PC is on the phone's hotspot. On another Wi-Fi hotspot the phone could not reach the VM, probably because of Wi-Fi bridging. It also survives restarting the VMs." |
| **Free API plan** | "EL and UECL return 403 on the free plan, so those competitions give no matches; the code skips a failing competition and publishes the others." |
| **90-minute rule on live data** | "Implemented through `regularTime`; verified against imitation responses, not yet a live extra-time match." |
| **Kick / leave / transfer admin** | "Covered by automated tests; I haven't tapped through them on a phone." |
| **One handler thread per connection** | "While a league is being created, other requests on that app's Server 2 connection wait; a known trade-off for simplicity and ordering." |
| **Chat** | "Global and league chat are live-only; there are no push notifications. Private messages arrive the next time the app connects." |
| **Joining needs Server 2** | "A new login to a league server validates the token with Server 2, so it must be reachable." |
| **One match day per league** | "A new `MATCHES` packet replaces the current day; predictions are wiped after scoring." |
| **No Android UI tests** | "The app was verified by hand, on the emulator and on a real phone." |

---

## 11. Cheat sheets

### 11.1 Commands

```sh
scripts/start-db.sh                      # both PostgreSQL containers
scripts/check-api.sh                     # test the football-data.org key
scripts/server1.sh                       # Server 1 (real data if a key is set)
MATCH_SOURCE=mock scripts/server1.sh     # Server 1 with invented matches (typed demo)
KICKOFF_DELAY_MINUTES=2 MATCH_SOURCE=mock scripts/server1.sh   # quick lock for a demo
PUBLIC_HOST=127.0.0.1 scripts/server2.sh          # Server 2, leagues as processes (USB phone)
scripts/k8s-up.sh && PUBLIC_HOST=127.0.0.1 scripts/server2.sh k8s   # leagues as k3s pods
scripts/phone-usb.sh                     # forward ports, install, open app on the USB phone
scripts/install-app.sh                   # emulator install
scripts/vm-set-ip.sh                     # on VM-B, after its or VM-A's address changed
./gradlew test                           # all tests (Docker must run)
./gradlew build                          # everything incl. the debug APK
scripts/reset.sh                         # DELETES all data (asks first)
```

Server 1 console: `matches` · `list` · `results` · `results 2:1 0:0 x 1:3` · `quit`

### 11.2 Where is...? (open this file)

| Question | File : line |
|---|---|
| The wire format | `common/…/protocol/FrameCodec.java:14,25` |
| Request / packet / push | `common/…/net/Connection.java:62,73,79` |
| Reconnect with backoff | `common/…/net/PersistentConnection.java:52` |
| Constant-time secret check | `common/…/config/Secrets.java:31` |
| The 08:00 / 01:00 schedule | `server1/…/Scheduler.java:22,42,54,82` |
| Outbox transaction | `server1/…/Database.java:44` |
| Packet delivery from Server 1 | `server1/…/Server1.java:246` |
| Real API, UTC/Skopje, 90-minute rule | `server1/…/football/FootballDataMatchSource.java:54,133,140` |
| Server 2 front door | `server2/…/Server2.java:195` |
| Create league flow | `server2/…/Server2.java:327` |
| Reconcile loop | `server2/…/Server2.java:153` |
| Register / login / session | `server2/…/AccountService.java:39,66,101` |
| Admin rules in SQL | `server2/…/LeagueRepository.java:64,80,180` |
| Per-league delivery workers | `server2/…/DeliveryService.java:41,55,66` |
| Kubernetes resources | `server2/…/KubernetesLeagueLauncher.java:98,204,253` |
| League server handlers | `league-server/…/LeagueServer.java:77,111,159` |
| Idempotency | `league-server/…/LeagueStore.java:435` |
| Open new day / lock time | `league-server/…/LeagueStore.java:99,111` |
| Save predictions + lock check | `league-server/…/LeagueStore.java:184,188` |
| Hide others' predictions | `league-server/…/LeagueStore.java:213,255` |
| Scoring day | `league-server/…/LeagueStore.java:127,160` |
| 3 / 1 / 0 rule | `league-server/…/ScoringRule.java:14` |
| Ranking and ties | `league-server/…/Ranking.java:22` |
| Achievements | `league-server/…/AchievementRules.java:54` |
| Private message mailbox | `league-server/…/LeagueStore.java:360,380,393` |
| App networking hub | `client-android/…/data/Repository.java` (`:112`, `:272`, `:408`, `:440`) |
| Reload on change | `client-android/…/ui/MainViewModel.java:102` |
| Prediction screen and countdown | `client-android/…/ui/PredictFragment.java:76,183,229` |
| Encrypted token | `client-android/…/data/TokenStore.java:33,51,85` |

### 11.3 Glossary

| Term | Meaning |
|---|---|
| **League** | A private group of players with one leaderboard, following one or more competitions |
| **Competition** | A football-data.org code: CL, EL, UECL, PL, PD, BL1, SA |
| **Match day** | All matches on one calendar date (Europe/Skopje) for a league's competitions |
| **Lock** | First kickoff of the league's matches that day; predictions can't change after |
| **Voided** | Postponed, cancelled, suspended or unsettled by 06:00; counts for nothing |
| **Envelope** | The JSON object in every frame (`type`, `requestId`, `packetId`, `payload`) |
| **Request / Packet / Push** | Answered / acknowledged and idempotent / fire-and-forget |
| **Outbox / delivery queue** | Database tables holding packets until the receiver ACKs (Server 1 / Server 2) |
| **Idempotent** | Doing it twice has the same effect as doing it once |
| **Reconcile** | Periodically making reality match the desired state in the database |
| **Thin Dockerfile** | The 5-line per-league Dockerfile on a shared base image |
| **NodePort** | A Kubernetes Service type opening a fixed port on the node; here equal to the league port |
| **PVC** | PersistentVolumeClaim: storage that outlives a pod |
| **Attachment** | A `Connection`'s slot recording who is on the other end |
| **DTO** | Data Transfer Object: a plain class that becomes a JSON payload |

### 11.4 Further reading in the repo

`docs/SYSTEM_OVERVIEW.md` (long technical tour), `docs/PROJECT_GUIDE.md` (file-by-file),
`docs/Final_Plan_Football_Prediction_System.md` (agreed design), `docs/SETUP_GUIDE.md` (running it,
including a real phone), `docs/VM_TEST_GUIDE.md` (two VMs), `docs/HANDOFF.md` (current state), `docs/PRESENTATION_QA.mk.md` (earlier
Macedonian Q&A).
