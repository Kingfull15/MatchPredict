# MatchPredict: How the Whole System Works

A guided tour of every part of the distributed system: what each program does, how they talk to
each other, where data lives, and what happens step by step in the main scenarios.

It describes the code as it is in the working tree. For the
original design decisions see [`Final_Plan_Football_Prediction_System.md`](Final_Plan_Football_Prediction_System.md);
for running it see [`SETUP_GUIDE.md`](SETUP_GUIDE.md); for project state see [`HANDOFF.md`](HANDOFF.md).

**Contents**

1. [The idea in one minute](#1-the-idea-in-one-minute)
2. [The big picture](#2-the-big-picture)
3. [Repository layout](#3-repository-layout)
4. [The wire protocol (`common`)](#4-the-wire-protocol-common)
5. [Server 1: matches and results](#5-server-1-matches-and-results)
6. [Server 2: gateway and orchestrator](#6-server-2-gateway-and-orchestrator)
7. [The league server](#7-the-league-server)
8. [The Android app](#8-the-android-app)
9. [Scenarios, step by step](#9-scenarios-step-by-step)
10. [Reliability: how nothing gets lost](#10-reliability-how-nothing-gets-lost)
11. [Security model](#11-security-model)
12. [Deployment and scripts](#12-deployment-and-scripts)
13. [Tests](#13-tests)
14. [Configuration reference](#14-configuration-reference)
15. [Known limits and sharp edges](#15-known-limits-and-sharp-edges)
16. [Glossary](#16-glossary)

---

## 1. The idea in one minute

MatchPredict is a **football score-prediction game** for groups of friends.

- A user registers in the Android app and either **creates a league** or **joins** one with a
  6-character code (the league admin must approve).
- A league follows one or more competitions: **Champions League (CL)**, **Europa League (EL)**,
  **Conference League (UECL)**, **Premier League (PL)**, **La Liga (PD)**, **Bundesliga (BL1)**,
  **Serie A (SA)**. With the football-data.org free plan, EL returns 403 (not included) and UECL
  is not offered at all, so those two give no matches until another data source or plan is used;
  Server 1 skips a competition that fails and still publishes the others.
- Every morning (08:00 Europe/Skopje) the day's matches appear. Players predict the score of each
  match. All predictions **lock at the first kickoff** of the day.
- After the games, results arrive overnight (01:00) and are scored: **3 points** for the exact
  score, **1 point** for the right outcome (home win / draw / away win), otherwise 0. Only the
  **90-minute score** counts (extra time and penalties are ignored).
- There is a **leaderboard**, **14 achievements**, and three kinds of **chat** (global, per
  league, private 1-to-1).

What makes it interesting technically is that **each league runs as its own server** (in
production: its own Kubernetes pod with its own volume), and the phone talks to that league server
directly.

---

## 2. The big picture

### 2.1 The four kinds of program

| Program | Module | How many | Role in one line |
|---|---|---|---|
| **Server 1** | `server1` | 1 | Gets match fixtures and results from football-data.org (or invented mock data) and hands them out per league |
| **Server 2** | `server2` | 1 | Front door: accounts, sessions, leagues, join requests, global chat, relays Server 1's data to leagues, and **starts/stops the league servers** |
| **League server** | `league-server` | 1 per league | Owns one league's predictions, scoring, leaderboard, achievements, league chat and private chat |
| **Android app** | `client-android` | many | The user interface; talks to Server 2 and to each league server of the user |

Plus one shared library, **`common`**, used by all four (it also runs on Android): the wire
protocol, the connection classes, and all the message classes ("DTOs").

### 2.2 Who talks to whom

```
 football-data.org  (public HTTPS API)
        ^
        | HTTPS, X-Auth-Token, rate-limited
 +------+-------+   TCP :7001    +------------------+   TCP :7000    +---------------------+
 |   Server 1   |<-------------->|     Server 2     |<-------------->|    League server    |
 |  matches &   |  Server 2 dials|  accounts,       | league server  |  (one per league)   |
 |  results     |  Server 1      |  leagues, relay, | dials Server 2 |  H2 file database   |
 |  PostgreSQL  |                |  global chat,    |                |  own port           |
 |  :5433       |                |  launches leagues|                +----------^----------+
 +--------------+                |  PostgreSQL :5434|                           |
                                 +--------^---------+                           | TCP, direct
                                          |                                     | (address given
                                          | TCP :7000                           |  by Server 2)
                                 +--------+-------------------------------------+---+
                                 |                  Android app                      |
                                 |  1 connection to Server 2 + 1 per league          |
                                 |  Room database keeps chat history on the phone    |
                                 +---------------------------------------------------+
```

Important details about the arrows:

- **Server 2 connects to Server 1**, not the other way round. Server 1 only ever *answers*, and
  pushes packets down the connection Server 2 opened.
- **A league server connects to Server 2** (it is told Server 2's address through its
  environment). Server 2 does not know a league server's address; it just receives its hello.
- **The phone connects to league servers directly.** Server 2 only tells the phone *where*
  (`host` and `port` in `LeagueInfo`). Server 2 is not in the data path for predictions,
  leaderboards or league/private chat.
- Everything is **raw TCP** carrying **length-prefixed JSON**. No HTTP between our own parts.

### 2.3 Who owns which data

| Data | Owner | Storage |
|---|---|---|
| Users, password hashes, sessions | Server 2 | PostgreSQL (`server2` DB) |
| Leagues, members, join requests, ports, tokens | Server 2 | PostgreSQL (`server2` DB) |
| Which leagues exist and what they follow (copy) | Server 1 | PostgreSQL (`server1` DB) |
| Match days, job log, outgoing packet queue | Server 1 | PostgreSQL (`server1` DB) |
| Predictions, points, achievements, today's matches | League server | H2 file in the league's data folder |
| Private messages **in transit** | League server | H2 (deleted once the phone has them) |
| **Chat history** | The phone | Room (SQLite) on each device; servers keep none |
| Session token | The phone | Encrypted with an Android Keystore key |

---

## 3. Repository layout

```
MatchPredict/
├── common/            Shared Java 17 library: protocol, networking, DTOs, config helpers
├── server1/           Matches & results server (Java 21, PostgreSQL, Flyway, Hikari)
├── server2/           Gateway & orchestrator (Java 21, PostgreSQL, fabric8, docker-java, BCrypt)
├── league-server/     One-per-league server (Java 21, embedded H2)
├── client-android/    The Android app (Java 17, minSdk 26, Room, Material)
├── deploy/            Base image Dockerfile, k3s registry config, two-VM guide + systemd units
├── scripts/           Helper shell scripts (start DBs, run servers, k3s, install app, reset)
├── docs/              Plan, setup guide, handoff, this file, UI wireframes
├── config/            secrets.env.example (the real secrets.env is git-ignored)
├── docker-compose.yml Two PostgreSQL containers (Server 1 DB on 5433, Server 2 DB on 5434)
├── gradle/libs.versions.toml   All dependency versions in one place
└── settings.gradle    Modules: common, server1, server2, league-server, client-android
```

Language: **Java everywhere**. Servers use JDK 21; `common` and the app are Java 17 so Android
can use them.

---

## 4. The wire protocol (`common`)

Everything in `common/src/main/java/com/matchpredict/common/`.

### 4.1 Frames and envelopes

Each message on a socket is a **frame**: a 4-byte big-endian length followed by a UTF-8 JSON body
(`protocol/FrameCodec.java`). A frame may not exceed **1 MiB**; larger or zero-length frames are
rejected.

The JSON body is always an **`Envelope`** (`protocol/Envelope.java`):

| Field | Meaning |
|---|---|
| `type` | Message type, e.g. `LOGIN`, `MATCHES` (all constants are in `protocol/MessageType.java`) |
| `requestId` | Set on a request that expects an answer; copied onto the answer |
| `packetId` | Set on a **packet** that must be acknowledged (see below) |
| `payload` | Arbitrary JSON, parsed into a DTO by the receiver |

`protocol/Json.java` holds the shared Jackson `ObjectMapper` (unknown fields are ignored, so
versions can differ slightly).

### 4.2 Three kinds of message

| Kind | Sender expects | Mechanism |
|---|---|---|
| **Request** | A `RESPONSE` (payload = result) or `ERROR` (code + message) | `Connection.request(...)`, correlated by `requestId`, with a timeout |
| **Packet** | An `ACK` with the same `packetId` | `Connection.sendPacket(...)`. The receiver must treat a repeated `packetId` as "already done" (idempotent). Used for the reliable server-to-server data flow |
| **Push** | Nothing | `Connection.push(...)`. Fire-and-forget notifications such as `DAY_CHANGED` or `GLOBAL_MESSAGE` |

### 4.3 `Connection`: two-way messaging on one socket

`net/Connection.java` is the core class used by every program.

- A **reader thread** reads frames. `RESPONSE`/`ERROR`/`ACK` complete the matching waiting
  `CompletableFuture` immediately.
- Everything else (incoming requests, pushes, packets) is queued to a **single handler thread**
  per connection, so messages from one peer are handled **one at a time, in arrival order**. A
  handler may itself send a request and wait for the reply without blocking the reader. (The flip
  side: a slow handler delays later messages on that same connection.)
- A handler returns an object (becomes the `RESPONSE`), or returns normally for a packet (becomes
  the `ACK`), or throws a `ServiceException(code, message)` (becomes an `ERROR`). Any other
  exception becomes a generic `INTERNAL` error.
- Each connection has an **attachment** slot: servers store "who is on the other end" there (a
  logged-in user, a league link, a verified Server 2).
- When the connection closes, all pending futures fail and `onClose` listeners run.

Supporting classes:

| Class | Purpose |
|---|---|
| `net/Transport`, `net/TcpTransport` | The only thing that knows about the wire (so TCP could be swapped for WebSocket). TCP_NODELAY and keep-alive on; 5 s connect timeout |
| `net/SocketServer` | The accept loop used by all three servers. Can bind several comma-separated addresses on one port. Keeps the set of live connections |
| `net/PersistentConnection` | A connection to another *server* that reconnects forever with exponential backoff (0.5 s up to 10 s) and re-runs a "setup" step (the hello) after every reconnect |
| `net/MessageHandler` | The one-method interface servers implement |
| `net/ServiceException` | An expected failure that carries an `ErrorCode` to the other side |

### 4.4 All message types, by direction

| Direction | Types |
|---|---|
| Replies | `RESPONSE`, `ERROR`, `ACK` |
| **App → Server 2** | `REGISTER`, `LOGIN`, `AUTH`, `LOGOUT`, `CREATE_LEAGUE`, `JOIN_LEAGUE`, `MY_LEAGUES`, `PENDING_REQUESTS`, `DECIDE_REQUEST`, `LEAGUE_MEMBERS`, `KICK_MEMBER`, `LEAVE_LEAGUE`, `TRANSFER_ADMIN`, `DELETE_LEAGUE`, `SEND_GLOBAL` |
| **Server 2 → app** (push) | `GLOBAL_MESSAGE`, `JOIN_REQUESTS_CHANGED`, `LEAGUES_CHANGED` |
| **App → league server** | `AUTH`, `GET_DAY`, `SAVE_PREDICTIONS`, `LEADERBOARD`, `ACHIEVEMENTS`, `SEND_LEAGUE`, `SEND_PRIVATE`, `PENDING_PRIVATE`, `PRIVATE_ACK` |
| **League server → app** (push) | `LEAGUE_MESSAGE`, `PRIVATE_MESSAGE`, `DAY_CHANGED`, `LEADERBOARD_CHANGED` |
| **Server 2 → Server 1** | `SERVER2_HELLO`, `ADD_LEAGUE`, `REMOVE_LEAGUE`, `SEND_TODAY` |
| **Server 1 → Server 2** (packets) | `MATCHES`, `RESULTS` |
| **League server → Server 2** | `LEAGUE_HELLO`, `VALIDATE_TOKEN` |
| **Server 2 → league server** (packets) | `MATCHES`, `RESULTS` (relayed), `MEMBERS`, `MEMBER_REMOVED` |

### 4.5 Error codes (`protocol/ErrorCode.java`)

Machine-readable strings. The app maps each to a localizable text in `strings.xml`
(`ui/Texts.java`). Examples: `WRONG_CREDENTIALS`, `USERNAME_TAKEN`, `INVALID_LEAGUE_NAME`,
`NO_COMPETITION`, `UNKNOWN_CODE`, `ALREADY_MEMBER`, `ALREADY_REQUESTED`, `NOT_ADMIN`,
`NOT_MEMBER`, `LOCKED`, `INVALID_PREDICTION`, `INVALID_MESSAGE`, `ADMIN_CANNOT_LEAVE`,
`CREATION_FAILED`, `UPSTREAM_UNAVAILABLE`, `UNAUTHORIZED`, `INTERNAL`.

### 4.6 The DTOs (`dto/`)

Plain public-field classes that become the JSON payloads (`ChatMessage` and `ChatMessageList` are
instead immutable, with getters). Grouped by purpose:

| Area | Classes |
|---|---|
| Accounts | `RegisterRequest`, `LoginRequest`, `Session` (token + user id + name), `TokenRequest`, `Member`, `MemberList` (also carries `adminId`) |
| Leagues | `CreateLeagueRequest`, `LeagueInfo` (id, name, admin?, join code for admin only, competitions, **host, port**), `LeagueList`, `LeagueRef`, `MemberRef`, `JoinRequest`, `JoinReply`, `PendingRequest`, `PendingList`, `Decision` |
| Football data | `Match`, `MatchResult` (finished or *voided*), `MatchesPacket`, `ResultsPacket` |
| The game | `Prediction`, `SavePredictionsRequest`, `DayView`, `DayMatch`, `PlayerPrediction`, `Leaderboard`, `LeaderboardEntry`, `AchievementList`, `AchievementEntry`, `AchievementHolder` |
| Chat | `ChatMessage`, `ChatMessageList`, `IdList` |
| Server-to-server | `ServerHello` (shared secret), `LeagueHello` (league id + token), `LeagueRegistration`, `ValidateTokenRequest`, `ErrorBody` |

### 4.7 Shared rules and config

| File | Content |
|---|---|
| `protocol/Competition.java` | The seven codes `CL`, `EL`, `UECL`, `PL`, `PD`, `BL1`, `SA` |
| `protocol/Achievement.java` | The 14 achievement codes, in display order |
| `protocol/ChatRules.java` | Max message length 1000, max id length 64, `clean(text)` trims and validates |
| `config/Env.java` | Read environment variables with defaults (`get`, `getInt`, `require`) |
| `config/Secrets.java` | Loads `SERVER_SECRET`. The built-in development secret is **refused** if a server listens on anything other than loopback; real secrets must be at least 16 chars. Compares in constant time |

---

## 5. Server 1: matches and results

`server1/src/main/java/com/matchpredict/server1/`. Default port **7001**. Database: PostgreSQL
`server1` (port 5433 in dev).

### 5.1 Purpose

Server 1 is the only part that knows about real-world football. Every morning it fetches the
day's matches; every night it fetches the final scores. It does not know about users, only about
**leagues and which competitions each follows**, and it builds **one packet per league** containing
only that league's competitions.

### 5.2 Files

| File | What it does |
|---|---|
| `Server1Main` | Entry point. Chooses the match source (real or mock), builds the server, starts the schedule, then runs an **interactive console** (`matches`, `results`, `results 2:1 x 0:0`, `list`, `quit`). Also supports `check-api` |
| `Server1` | The server proper: socket handler, publishing logic, packet delivery loop |
| `Scheduler` | Decides what is due *now* by looking at the clock and the job log; catches up after downtime |
| `Database` | Match days, the job log and the **outbox** (all writes in transactions) |
| `LeagueRepository` | The registered leagues and their competition subscriptions |
| `MatchDay` | Record: id, date, competitions asked for, the matches |
| `MatchSource` | Interface: `fetchMatches(date, competitions)` and `fetchResults(matches)` |
| `football/FootballDataMatchSource` | Real implementation (football-data.org v4) |
| `mock/MockMatchSource` | Invented fixtures and random scores for demos |
| `resources/db/server1/V1__init.sql`, `V2__schedule.sql` | Flyway migrations (see 5.6) |

### 5.3 What Server 1 accepts

Only one peer is expected: Server 2. The first message on a connection must be `SERVER2_HELLO`
with the shared secret (checked in constant time); anything else gets `UNAUTHORIZED`. After that:

| Message | Effect |
|---|---|
| `ADD_LEAGUE` | Store/refresh a league and its competitions (replaces old subscriptions) |
| `REMOVE_LEAGUE` | Delete a league |
| `SEND_TODAY` | A league was created *during* the day: give it today's matches now (see 9.2) |

### 5.4 The daily schedule (real data)

All times are **Europe/Skopje**. `Scheduler.tick()` runs every 20 seconds and is written so it can
be called at any moment (including after a restart):

1. **Close old days first.** If the oldest unfinished match day is from an earlier date, then once
   it is **01:00 on the following day**, fetch results.
   - If every match is settled, send the results and mark the day closed.
   - If some match is not settled yet, **retry every 30 minutes**.
   - From **06:00** this is the last attempt: send what is known and **void** everything still
     unsettled.
2. **Fetch today's matches** once it is **08:00** or later, if the `MATCHES` job for today is not
   already `DONE` in `job_log`. On failure retry every 5 minutes.

Since step 1 must finish before step 2 starts, a day is never opened while the previous one still
awaits results.

`Server1.fetchScheduledDay` only asks the API for competitions **some league actually follows**
(saves rate-limited API calls).

### 5.5 Publishing: matches and results

**Publishing matches** (`Server1.publish`):

1. Fetch matches from the source.
2. Create a `MatchDay` with id `YYYY-MM-DD-<8 random chars>`.
3. For each registered league, filter the matches to the league's competitions and build a
   `MatchesPacket`. A league with no matches that day gets no packet.
4. In **one database transaction**: save the match day, insert the packets into the **outbox**,
   mark the job done.

**Publishing results** (`Server1.close`):

1. For each league, build a `ResultsPacket` covering that league's matches; any match with no
   result becomes **voided**.
2. In one transaction: queue packets, mark the day `results_sent`, log the job.

**Delivery:** a thread runs every 500 ms. While Server 2 is connected, it takes the **oldest
packet in the outbox**, sends it with `sendPacket` and waits up to 10 s for the `ACK`. Only after
the ACK is the row deleted. If Server 2 is down, packets simply stay queued.

### 5.6 Database tables

| Table | Columns / purpose |
|---|---|
| `leagues` | `id`, `name`: leagues registered by Server 2 |
| `subscriptions` | `league_id`, `football_league`: which competitions each league follows |
| `job_log` | `job_date`, `job_type` (MATCHES/RESULTS), `status` (DONE/FAILED): so a restart neither repeats nor skips a job |
| `match_days` | `id`, `day_date`, `competitions`, `matches` (JSON text), `results_sent` |
| `outbox` | `id`, `packet_id` (unique), `type`, `payload`: packets awaiting an ACK |

### 5.7 `FootballDataMatchSource` (real data)

- Calls `https://api.football-data.org/v4/competitions/{code}/matches?dateFrom=..&dateTo=..`
  with the `X-Auth-Token` header.
- The API filters by **UTC** date, so it asks for the day before and after and then keeps only
  matches whose kickoff falls on the target date **in Europe/Skopje**. Cancelled and postponed
  matches are skipped.
- Match ids are prefixed `fd-` (e.g. `fd-441822`) so real and mock ids cannot be confused. Team
  names prefer the API's `shortName`.
- **Rate limiting:** it respects the `X-RequestsAvailable` / `X-RequestCounter-Reset` headers and
  HTTP 429 by sleeping (up to 65 s) before the next call.
- **Result mapping** (`result(...)`): `POSTPONED/CANCELLED/SUSPENDED` → *voided*;
  `FINISHED/AWARDED` → the score; anything else → *not settled yet*. If the match went to extra
  time or penalties (`score.duration` is not `REGULAR`), it uses the **`regularTime`** score so
  the 90-minute rule holds. A match that moved to another date is fetched individually by id.
- `check(out)` powers `scripts/check-api.sh`: it prints OK/FAILED for each competition.

### 5.8 `MockMatchSource` (demos)

Invents 2 matches per requested competition from a list of real club names, kicking off
`KICKOFF_DELAY_MINUTES` (default 5) after "now", 15 minutes apart. Results are random (biased to
low goal counts). With mock data the schedule is off by default and you drive Server 1 by typing
in its console.

---

## 6. Server 2: gateway and orchestrator

`server2/src/main/java/com/matchpredict/server2/`. Default port **7000**. Database: PostgreSQL
`server2` (port 5434 in dev).

### 6.1 Purpose

Server 2 does five jobs:

1. **Accounts and sessions** (register, login, token auth).
2. **League management** (create, join with approval, kick, leave, transfer admin, delete).
3. **Global chat** (live broadcast to every connected user).
4. **Relay**: receives `MATCHES`/`RESULTS` from Server 1, stores them, and delivers them reliably
   to the right league server.
5. **Orchestration**: actually starts, restarts and deletes league servers (as local processes in
   development, as Kubernetes deployments in production).

### 6.2 Files

| File | What it does |
|---|---|
| `Server2Main` | Entry point: reads configuration, picks the launcher (`process` or `kubernetes`), starts everything |
| `Server2` | The heart: message handler for clients **and** league servers, league lifecycle, reconcile loop |
| `AccountService` | Registration, login, session tokens |
| `LeagueRepository` | All league/member/request/queue SQL |
| `DeliveryService` | Reliable per-league packet delivery |
| `LeagueLauncher` | Interface for "run a league server somewhere" |
| `ProcessLeagueLauncher` | Dev implementation: a local `java` process per league |
| `KubernetesLeagueLauncher` | Production implementation: image + Deployment + volume + Secret + NodePort Service |
| `ThinDockerfile` | Generates the tiny per-league Dockerfile |
| `Sql` | Small JDBC helper (queries, updates, transactions) |
| `resources/db/server2/V1__init.sql`, `V2__orchestration.sql` | Flyway migrations |

### 6.3 Database tables

| Table | Purpose |
|---|---|
| `users` | `id`, `username`, `email`, `password_hash`. Unique indexes on `LOWER(username)` and `LOWER(email)` |
| `sessions` | `token_hash` (**only the SHA-256 of the token** is stored), `user_id`, `expires_at` (30 days) |
| `leagues` | `id`, `name`, `admin_user_id`, `join_code` (unique), `football_leagues`, `port` (unique), `token` (the league server's secret), `status` = `CREATING` / `ACTIVE` / `DELETING` |
| `league_members` | `(league_id, user_id)`, `joined_at` |
| `join_requests` | `id`, league, user, `status` PENDING/ACCEPTED/DECLINED. A partial unique index allows only **one pending request** per user per league |
| `delivery_queue` | `id`, `league_id`, `packet_id` (unique), `type`, `payload`: packets waiting for a league server's ACK |

### 6.4 Accounts (`AccountService`)

- **Register** validates: username `[A-Za-z0-9_]{3,20}`, a plausible email (≤254 chars), password
  6+ characters and ≤72 UTF-8 bytes (BCrypt's limit). The password is stored as a **BCrypt** hash
  (cost 11). Duplicate username/email are detected via the database's unique-violation and
  reported as `USERNAME_TAKEN` / `EMAIL_TAKEN`.
- **Login** is case-insensitive on the username. For an unknown user it still runs a BCrypt
  verification against a dummy hash so "no such user" and "wrong password" take the same time.
- **Sessions:** a new random 32-byte token (URL-safe Base64) is created per login/registration;
  only its SHA-256 goes into the database. `authenticate(token)` looks it up and checks expiry.
  `logout` deletes the row.

### 6.5 The client message handler

A connection to Server 2 can be one of three things, decided by the first message:

| First message | The connection is... | Stored in attachment |
|---|---|---|
| `REGISTER`, `LOGIN` or `AUTH` | A logged-in **app** | `ClientSession(user, token)` |
| `LEAGUE_HELLO` | A **league server** | `LeagueLink(leagueId)` |
| anything else | Rejected with `UNAUTHORIZED` | |

Once logged in, an app may use: `LOGOUT`, `CREATE_LEAGUE`, `JOIN_LEAGUE`, `MY_LEAGUES`,
`PENDING_REQUESTS`, `DECIDE_REQUEST`, `LEAGUE_MEMBERS`, `KICK_MEMBER`, `LEAVE_LEAGUE`,
`TRANSFER_ADMIN`, `DELETE_LEAGUE`, `SEND_GLOBAL`.

League servers use `LEAGUE_HELLO` and `VALIDATE_TOKEN`.

### 6.6 League lifecycle and states

```
 insert ──► CREATING ──(league server says hello, SEND_TODAY done)──► ACTIVE
               │                                                        │
               │ failure / Server 2 restarted while creating            │ admin deletes
               ▼                                                        ▼
            DELETING ◄──────────────────────────────────────────────────┘
               │  (tearDown: remove deployment + volume, tell Server 1, delete row)
               ▼
             gone   (if a step fails the league stays DELETING and is retried every 30 s)
```

**Creating a league** (`createLeague`), in order:

1. Validate the name (3–40 chars, no control characters, whitespace collapsed) and that at least
   one known competition is selected.
2. Under a lock: generate a 6-character **join code** (alphabet without look-alike characters
   `0 O 1 I`), find a **free port** in the league port range, make a random **league token**, and
   insert the league as `CREATING` with the creator as admin and first member.
3. Tell **Server 1** `ADD_LEAGUE`.
4. **Launch** the league server (`launcher.create`).
5. Wait until the new league server connects and sends `LEAGUE_HELLO` (up to the launch timeout:
   30 s for processes, 150 s for Kubernetes). It fails early if the process/deployment disappears.
6. Tell Server 1 `SEND_TODAY` (the league gets today's matches if a day is open).
7. Mark the league `ACTIVE` and answer the app with the `LeagueInfo`.

If **any** step throws, the league is marked `DELETING` and torn down (rollback), and the user
gets `CREATION_FAILED`.

**Join flow:**

1. The user sends `JOIN_LEAGUE` with a code → `UNKNOWN_CODE` if no active league matches,
   `ALREADY_MEMBER` / `ALREADY_REQUESTED` as appropriate; otherwise a pending request is stored and
   the admin gets a `JOIN_REQUESTS_CHANGED` push.
2. The admin sees it via `PENDING_REQUESTS` and answers with `DECIDE_REQUEST` (id + accept?). Only
   the league's admin may decide.
3. If accepted, the user becomes a member, a `MEMBERS` packet (the full member list) is queued for
   the league server and delivered, and the new member gets a `LEAGUES_CHANGED` push so the league
   appears in their app.

**Removing a member** (kick by admin, or leave): in **one database transaction** the member row is
deleted and a `MEMBER_REMOVED` packet is queued. Rules enforced in `LeagueRepository`: only the
admin may kick; anyone but the admin may leave; **the admin cannot leave** (`ADMIN_CANNOT_LEAVE`;
transfer first); kicking yourself is refused. **Transfer admin** requires the target to be a
member. Everyone in the league gets `LEAGUES_CHANGED` (and `JOIN_REQUESTS_CHANGED` for the admin
change).

**Deleting a league:** only the admin; marks `DELETING`, notifies members, and runs `tearDown`.

**`tearDown`:** `launcher.remove` (stop and delete deployment/process and data) → `REMOVE_LEAGUE`
to Server 1 → delete the league row (which cascades to members, requests and queued packets).

### 6.7 The reconcile loop

Every 30 seconds (and 2 s after start) `reconcile()`:

- Retries `tearDown` for every league in `DELETING`.
- For every `ACTIVE` league, if `launcher.isRunning(id)` is false (process died / deployment
  vanished), restarts it.

On **startup**, Server 2 discards leagues stuck in `CREATING` (marks them `DELETING`) and restarts
every `ACTIVE` league. A `lifecycle` lock ensures restart and teardown of a league never overlap.

### 6.8 Packet relay and `DeliveryService`

`handleServer1` (packets from Server 1):

1. Check it is a `MATCHES`/`RESULTS` packet with a `packetId`.
2. If the league no longer exists, drop it (but still ACK, so Server 1 stops resending).
3. **Store it in `delivery_queue`** (duplicate `packet_id` is ignored), *then* return normally,
   which sends the ACK to Server 1. So Server 1 deletes its copy only once Server 2 holds a
   durable copy.
4. Wake that league's delivery worker.

`DeliveryService` keeps one **Link per connected league server**, each with its **own
single-thread worker**, so one league's packets stay in order and a slow league doesn't delay the
others. A worker drains the queue oldest-first: send packet → wait ≤10 s for ACK → delete the row.
It also retries every 3 s and is woken immediately after new packets are queued. If the league
server is down, packets just wait; they flow as soon as it says hello again.

### 6.9 Global chat

`SEND_GLOBAL` validates (`ChatRules`), stamps the message with the **server's** view of sender
name and time (a client can't forge those), and broadcasts a `GLOBAL_MESSAGE` push to every logged-in
connection on a dedicated broadcaster thread (so a slow client can't delay the sender's reply).
**Nothing is stored**: only people connected at that moment see it.

### 6.10 League launchers

`LeagueLauncher` is the abstraction: `create`, `restart`, `isRunning`, `isPortFree`, `remove`,
`shutdown`. Chosen with `LAUNCHER=process|kubernetes`.

**`ProcessLeagueLauncher` (development)**

- Starts `java -Xmx128m -cp <league-server/lib/*> com.matchpredict.league.LeagueServerMain` as a
  child process per league.
- Passes configuration through environment variables: `LEAGUE_ID`, `LEAGUE_NAME`,
  `FOOTBALL_LEAGUES`, `LEAGUE_PORT`, `LEAGUE_TOKEN`, `DATA_DIR`, `BIND_ADDRESS`, `SERVER2_HOST`,
  `SERVER2_PORT`, and `PARENT_PID` (so the league server exits when Server 2 dies).
- Data lives in `data/leagues/league-<id>/` (log in `league.log`). Ports 32000–32099.
- `remove` stops the process and deletes the folder. `shutdown` stops all processes but keeps data.

**`KubernetesLeagueLauncher` (production)**

For each league it creates and keeps in sync, in namespace `matchpredict`:

| Resource | Details |
|---|---|
| **Image** | A "thin" image `REGISTRY/matchpredict-league-<id>:latest` built with docker-java from `ThinDockerfile` and pushed to the local registry |
| **PersistentVolumeClaim** | `league-<id>`, 100Mi, mounted at `/data`: the league's database survives pod restarts |
| **Secret** | `league-<id>` holding `LEAGUE_TOKEN` |
| **Deployment** | 1 replica, strategy **Recreate** (two pods must never open the same database file), TCP readiness and liveness probes, memory request 96Mi / limit 256Mi, no service-account token mounted, `fsGroup` 10001 so the unprivileged user can write the volume |
| **Service** | Type **NodePort**, with the node port **equal to the league's port** (30100–30119 locally, 30000–32767 on VMs), so clients simply connect to `host:port` |

Everything is applied with server-side apply, so `restart` is just "re-apply". `isRunning` is true
as long as the Deployment and Service exist (Kubernetes restarts crashing pods itself).
`isPortFree` checks no Service in the cluster uses that NodePort. `remove` deletes the four
resources and the image. `Server2` shutdown **does not stop the pods**; they keep running.

**`ThinDockerfile`** generates:

```dockerfile
FROM <shared base image>
ENV LEAGUE_ID=7
ENV LEAGUE_NAME="Friends League"
ENV FOOTBALL_LEAGUES="CL,PL"
VOLUME /data
CMD ["java", "-jar", "/app/league-server.jar"]
```

The league name is user input, so `quote()` escapes `\`, `"` and `$` and rejects control
characters, so a name can't inject extra Dockerfile instructions or expand variables.

**The shared base image** (`deploy/league-base/Dockerfile`): `eclipse-temurin:21-jre-alpine`, an
unprivileged user (uid 10001), the league-server jar and its libraries in `/app`, `DATA_DIR=/data`,
`BIND_ADDRESS=0.0.0.0`, `-Xmx128m`. Because the heavy layers are shared, creating a league only
adds a few bytes.

---

## 7. The league server

`league-server/src/main/java/com/matchpredict/league/`. Port is given by `LEAGUE_PORT`. One
instance per league, configured **only through environment variables** (`LeagueServerMain`).

### 7.1 Purpose

Everything that is specific to one league lives here: today's matches, the members' predictions,
scoring, the leaderboard, achievements and the league's chats. If one league is busy or broken,
others are unaffected.

### 7.2 Files

| File | What it does |
|---|---|
| `LeagueServerMain` | Reads environment, starts the server, exits if the parent Server 2 process ends (process mode) |
| `LeagueServer` | Two message handlers: one for apps, one for Server 2 |
| `LeagueStore` | All state, in an **H2 file database** (`WRITE_DELAY=0`: every commit hits disk) |
| `ScoringRule` | 3 / 1 / 0 points |
| `Ranking` | Sorting and shared ranks |
| `AchievementRules` | The 14 achievements |

### 7.3 Startup and the link to Server 2

1. Open (or create/upgrade) the H2 database in `DATA_DIR`.
2. Listen on `LEAGUE_PORT`.
3. Open a `PersistentConnection` to Server 2. After every (re)connect it sends
   **`LEAGUE_HELLO {leagueId, token}`**. Server 2 verifies the token against its database
   (constant-time compare) and replies with the **current member list**, which the league server
   saves. Server 2 now knows how to push packets to this league.

### 7.4 How an app authenticates

The league server has no user database. When an app sends **`AUTH {token}`**, the league server
forwards a **`VALIDATE_TOKEN {leagueId, token}`** request to Server 2 over its own connection.
Server 2 checks the session *and* that the user is a **member of this league**, and answers with the
member. The league server stores that member in the connection's attachment. If Server 2 is
unreachable the app gets `UPSTREAM_UNAVAILABLE`. (Consequence: a **new** app login to a league
server needs Server 2 reachable; connections that are already authenticated keep working.)

### 7.5 What Server 2 can send the league server (packets)

| Packet | Handling |
|---|---|
| `MEMBERS` | Merge the members into the `members` table, then push `LEADERBOARD_CHANGED` to connected apps |
| `MATCHES` | `applyMatches`: open a new match day (details below), push `DAY_CHANGED` |
| `RESULTS` | `applyResults`: score the day, push `DAY_CHANGED` and `LEADERBOARD_CHANGED` |
| `MEMBER_REMOVED` | Erase that member's progress, **disconnect their connections**, push `LEADERBOARD_CHANGED` |

Packets are checked to be for *this* league id. Each one is applied **in a single database
transaction together with recording its `packetId`** in `processed_packets`. A duplicate delivery
(Server 2 retrying because an ACK got lost) is detected and skipped but still ACKed, so
processing is **exactly-once in effect**.

### 7.6 What an app can ask a league server

| Request | Behaviour |
|---|---|
| `GET_DAY` | `DayView` for this player (see 7.8) |
| `SAVE_PREDICTIONS` | Validate and store predictions; reply with the fresh `DayView` |
| `LEADERBOARD` | Ranked entries |
| `ACHIEVEMENTS` | All 14 achievements with their holders and dates |
| `SEND_LEAGUE` | League chat: broadcast `LEAGUE_MESSAGE` to all connected members |
| `SEND_PRIVATE` | Hold the message and push `PRIVATE_MESSAGE` to the recipient if online |
| `PENDING_PRIVATE` | The held private messages for me (pages of 100) |
| `PRIVATE_ACK` | "My phone has stored these", so the server deletes them |

### 7.7 The H2 tables (`LeagueStore`)

| Table | Content |
|---|---|
| `members` | `user_id`, `username`, `points`, `exact_scores`, plus streak counters `streak`, `day_streak`, `predicted` |
| `match_day` | The **one current** day: `id`, `day_date`, `lock_at`, `scored` |
| `day_matches` | The day's matches and, once scored, `voided` / `home_goals` / `away_goals` |
| `predictions` | `(user_id, match_id)` → goals. **Cleared after scoring** |
| `settled_days` | Match days already scored (used to count days for *Top of the Table*) |
| `achievements` | `(user_id, code)` → first date earned |
| `private_messages` | Held private messages (≤500 per sender→recipient pair) |
| `processed_packets` | Packet ids already applied (idempotency) |

A league only ever holds **one match day at a time**. `ALTER TABLE ... ADD COLUMN IF NOT EXISTS`
upgrades older league files in place.

### 7.8 The prediction cycle in detail

**New day (`applyMatches`)**: ignored if the packet is a duplicate, has no matches, or is the day
already open. Otherwise it deletes the previous day's matches/predictions, stores the new day, and
sets **`lock_at` = the earliest kickoff among that league's matches**.

**Saving (`savePredictions`)**, all-or-nothing in one transaction. It is refused with:
- `LOCKED` if the day id doesn't match the current day, the day is already scored, or the server
  clock is at/after `lock_at`;
- `NOT_MEMBER` if the user isn't in the league;
- `INVALID_PREDICTION` if a match id is unknown or goals are outside 0–99.

Saving again before the lock simply overwrites (upsert). The first successful save of a player
awards **First Steps**.

**Viewing (`dayFor`)**: returns the matches ordered by kickoff, the player's own predictions, the
**lock time and the server's current time** (so the phone's countdown doesn't depend on its own
clock), flags `locked` / `scored`, and:
- **other players' predictions only after the lock** (so nobody can copy),
- the **results** once the day is scored.

**Scoring (`applyResults`)**, one transaction:
1. Reject if duplicate, no current day, already scored, or wrong day id.
2. Store each match's result; matches without a result count as **voided**.
3. If at least one match was actually played, `settle(...)`; a day where **every** match was
   voided changes nothing.
4. Delete all predictions, mark the day `scored`.

`settle` computes, for each member, the points of each played match (`ScoringRule`; `null` if they
didn't predict), runs `AchievementRules.settle`, then writes new totals/streaks and records newly
earned achievements.

### 7.9 Scoring and ranking

**`ScoringRule.points(predictedHome, predictedAway, home, away)`**

| Situation | Points |
|---|---|
| Exact score | 3 |
| Same outcome (home win / draw / away win), wrong score | 1 (this includes a predicted draw vs a different drawn score) |
| Otherwise | 0 |

**`Ranking.rank`** sorts by points (desc), then exact scores (desc), then username
(case-insensitive). Players **equal on both points and exact scores share a rank** (1, 2, 2, 4).

### 7.10 The 14 achievements (`AchievementRules`)

| Code | Condition |
|---|---|
| `FIRST_STEPS` | Save your first predictions |
| `BULLSEYE` | 1 exact score (total) |
| `SHARPSHOOTER` | 5 exact scores (total) |
| `ORACLE` | 25 exact scores (total) |
| `HAT_TRICK` | 3 or more exact scores on a single matchday |
| `PERFECT_DAY` | A matchday with at least 3 matches where **every** match scored ≥1 point |
| `ON_FIRE` | A streak of 5 matches in a row with ≥1 point |
| `UNSTOPPABLE` | A streak of 10 matches in a row with ≥1 point |
| `REGULAR` | Predicted on 7 matchdays in a row |
| `VETERAN` | 50 predictions made in total |
| `CENTURY` | 100 points in total |
| `DAY_WINNER` | Most points on a matchday (≥2 players took part, best score above 0; ties all win) |
| `CLIMBER` | Moved up 3 or more places in the standings after one matchday |
| `TOP_OF_THE_TABLE` | Rank 1 (shared allowed) after at least 3 settled matchdays, with at least 1 point |

Edge-case rules chosen in the implementation: a match you **didn't predict** breaks the ON_FIRE /
UNSTOPPABLE streaks; a matchday with **no predictions at all** breaks the REGULAR run; **voided
matches are ignored**; achievements are never lost and keep the **first** date earned. When a
member **leaves or is kicked**, their predictions, achievements, points and private messages in
this league are all deleted.

### 7.11 Chat on the league server

- **League chat** (`SEND_LEAGUE`): validated, stamped with the server's sender name and time,
  pushed live to every connected member. Not stored.
- **Private chat** (`SEND_PRIVATE`): both people must be members and not the same person. The
  message is **held** in `private_messages` (sending the same `id` twice has no effect) and pushed
  if the recipient is online. The recipient's phone saves it in Room and then sends `PRIVATE_ACK`;
  only then does the server delete its copy. On every reconnect the phone asks `PENDING_PRIVATE`
  to collect what it missed. So the server is a **mailbox**, never an archive.

---

## 8. The Android app

`client-android/`, package `com.matchpredict.app`. `minSdk 26`, `compileSdk/targetSdk 37`. The
server address is baked in at build time: `SERVER_HOST` (default `10.0.2.2`, the host PC as seen
from the emulator) and `SERVER_PORT` (default 7000); override with
`-PserverHost=<ip>`. **Debug builds** also show a *Server address (testing)* field on the login
screen: the address typed there is remembered, also across new builds, and wins over the built-in
one; emptying the field goes back to the built-in address. All user-visible text is in
`res/values/strings.xml` and the "glass" design (dark navy, translucent panels, yellow accent) in
`themes.xml` / `colors.xml`.

### 8.1 Layers

```
 Activities / Fragments (ui/)       ← screens; observe LiveData, show text and buttons
         │
 ViewModels (MainViewModel, SubmitViewModel)   ← what is currently shown; survive rotation
         │
 Repository (data/)                 ← ALL server talking; owns the connections
         │            │
  common.Connection   Room database (ChatDatabase) + TokenStore
```

### 8.2 `data/` package

| File | Purpose |
|---|---|
| `Repository` | The single gateway to the servers (see 8.3) |
| `TokenStore` | Saves the session token **encrypted** (AES-GCM, key held in the Android Keystore and never exported) along with username and user id in private SharedPreferences |
| `ChatDatabase`, `ChatDao`, `StoredMessage` | Room database of all chat messages on this phone. Primary key `(owner, chat, fromUserId, id)` with insert-ignore, so a message received twice is stored once. `owner` keeps different accounts' histories apart |
| `ChatKey` | Identifies a chat: `G` = global, `L<leagueId>` = league, `P<leagueId>:<peerId>` = private |
| `PrivateChat` | Query result row: one entry per private conversation (latest message) |
| `MatchPredictApp` | `Application` class; builds the single `Repository` |

### 8.3 `Repository`: how the app keeps its connections

- **One connection to Server 2** plus **one connection per league** (`Map<leagueId, Connection>`).
- Every connection is opened with `AUTH {token}` (Server 2 and league servers both answer with
  who the token belongs to). If a connection is closed, the next call transparently **opens a new
  one**.
- All blocking methods run on a thread pool through `run(task, callback)`, which posts the result
  back on the main thread. If any call gets `UNAUTHORIZED`, the stored session is wiped and
  `loggedOut` fires, sending the user to the login screen.
- **Timeouts:** 10 s normally, **200 s** for league creation (a pod must start), 90 s for delete.
- **`changes()`** is a LiveData "tick". It is bumped whenever a server pushes a notification
  (`DAY_CHANGED`, `LEADERBOARD_CHANGED`, `LEAGUES_CHANGED`, `JOIN_REQUESTS_CHANGED`) or a working
  connection drops. Screens listen and simply **reload**.
- **`keepConnected(leagues)`** keeps connections open to all of the user's leagues so live chat
  and pushes arrive, and closes connections to leagues the user left.
- **Push handling** (`pushHandler`): `GLOBAL_MESSAGE` and `LEAGUE_MESSAGE` are written to Room;
  `PRIVATE_MESSAGE` is written to Room and then `PRIVATE_ACK`ed; anything else just triggers
  `changed()`.
- **Private mail:** whenever a league connection opens, `fetchHeld` loops `PENDING_PRIVATE` until
  it returns nothing, storing each batch and ACKing it.
- **Sending chat:** the client generates a UUID `id` per message. If sending fails the screen
  reuses the **same id** when the user retries, and the servers de-duplicate, so a retry can't
  double-post.

### 8.4 Screens (`ui/`)

| Screen | What it shows / does |
|---|---|
| `LoginActivity`, `RegisterActivity` | Forms using `SubmitViewModel` (shows busy state, survives rotation, maps errors to texts). In debug builds the login form also has the server address field |
| `MainActivity` | The shell: content area and a **bottom navigation** with four tabs. Redirects to login if there's no session. Default tab: Leaderboard. Tells the ViewModel when the app is visible, and asks for the Android 17 *local network* permission if needed |
| `LeaderboardFragment` | League dropdown and two sub-tabs: **Standings** (ranked list) and **Achievements** (each with holders and dates) |
| `PredictFragment` | Today's matches, score inputs, a **countdown to the lock** computed from the **server's** clock, Save button. After the lock: fields become read-only and **other players' predictions** appear. After scoring: results shown. Typed-but-unsaved scores are kept as drafts in the ViewModel |
| `LeagueFragment` | Your leagues (with the join code for ones you admin), the inline **Join** field (code + button), the admin's **pending join requests** (accept/decline), **Create league** and **Log out** |
| `CreateLeagueActivity` | League name + competition checkboxes (all seven) |
| `LeagueDetailsActivity` | The gear screen: members; admin can **kick** or **make admin** (with confirmation); everyone can **leave**, admin can **delete** the league |
| `ChatFragment` | League dropdown and a list: Global chat, the league's chat, and your private conversations; button to start a new private chat (member picker) |
| `ConversationActivity` | One chat: message history from Room, input box, send. Keeps (re)connecting every 5 s while it is open |
| `LeaguePicker` | The shared league dropdown for Leaderboard/Predict/Chat |
| `BaseActivity` | Shared helpers: edge-to-edge insets, the local-network permission, `restartAt` |
| `Texts`, `AchievementTexts` | Map error codes, competition codes and achievement codes to `strings.xml` texts |

### 8.5 `MainViewModel`: loading and refreshing

It holds `LiveData` for the leagues, the selected league's leaderboard, achievements and day, and
the pending requests. `refresh()`:

1. Loads pending requests and my leagues.
2. Calls `keepConnected` for the leagues.
3. Picks the selected league (or the first) and loads **its leaderboard, achievements and day**
   from that league server.

A **generation counter** discards replies from older refreshes. If something fails, a banner shows
the error text and the whole load **retries every 5 seconds** while the app is visible.

---

## 9. Scenarios, step by step

### 9.1 Registering and logging in

```
App                         Server 2                     PostgreSQL
 | REGISTER {user,email,pw}    |                              |
 |---------------------------->| validate, BCrypt hash        |
 |                             |----INSERT users------------->|
 |                             |----INSERT sessions(hash)---->|
 |<-- RESPONSE {token,id,name}-|                              |
 | save token (Keystore-encrypted)                            |
```

On later launches the app skips this and sends `AUTH {token}`.

### 9.2 Creating a league (the most complex flow)

```
App        Server 2                 Server 1        k3s/Docker          League server
 |CREATE_LEAGUE |                      |                 |                      |
 |------------->| insert CREATING      |                 |                      |
 |              |--ADD_LEAGUE--------->| save league     |                      |
 |              |<-RESPONSE------------|                 |                      |
 |              |--build+push thin image---------------->|                      |
 |              |--PVC, Secret, Deployment, Service----->| starts pod           |
 |              |                                        |--------------------->| boots, opens H2
 |              |<-------------------------- LEAGUE_HELLO {id, token} ----------|
 |              |---RESPONSE: current members---------------------------------->|
 |              |--SEND_TODAY--------->| if a day is open today:                |
 |              |                      |  queue MATCHES packet for this league  |
 |              |<-RESPONSE------------|                                        |
 |              | status = ACTIVE      |                                        |
 |<-LeagueInfo--|  (host, port, join code)                                      |
 |                                                                               |
 |   later: Server 1 outbox → Server 2 (MATCHES) → delivery queue → league (ACK) |
```

If the league is created **after kickoff**, it still receives today's matches, but they are
already **locked**.

### 9.3 Joining a league

1. User B types the code → Server 2 stores a pending request and pushes `JOIN_REQUESTS_CHANGED`
   to admin A.
2. A opens the League tab (the push made the app reload), sees B's request, taps accept →
   `DECIDE_REQUEST`.
3. Server 2 adds B as a member, queues a `MEMBERS` packet, delivers it to the league server (the
   league server now knows B), and pushes `LEAGUES_CHANGED` to B.
4. B's app reloads, sees the league in `MY_LEAGUES` (with host and port), connects directly to the
   league server with `AUTH`, and the league server validates B's token with Server 2.

### 9.4 A full match day

| Time | Event |
|---|---|
| 08:00 | Server 1 `Scheduler` fetches matches for followed competitions, saves the day + one `MATCHES` packet per league into the **outbox** (one transaction) |
| ~08:00 | Delivery loop sends each packet to Server 2 → Server 2 stores it in `delivery_queue` and ACKs → Server 2 sends it to the league server → the league server applies it, ACKs, pushes `DAY_CHANGED` → phones reload and show the matches |
| Before first kickoff | Players save predictions (can change them freely) |
| First kickoff of that league's matches | **Lock.** Saving is refused with `LOCKED`; others' predictions become visible |
| Next day 01:00 | Server 1 fetches results (retrying every 30 min while any match is unsettled; at 06:00 it sends what it has and voids the rest) |
| Then | `RESULTS` packet travels Server 1 → Server 2 → league server. The league server scores in one transaction, updates points and achievements, clears predictions, pushes `DAY_CHANGED` + `LEADERBOARD_CHANGED` |
| 08:00 | Next day's matches arrive and replace the finished day |

### 9.5 A private message to an offline friend

1. A sends `SEND_PRIVATE` to the league server → the server holds it and replies with the stamped
   message; A's phone stores its copy in Room.
2. B is offline, so there's no push.
3. B opens the app later → connects to the league → `fetchHeld` calls `PENDING_PRIVATE`, stores the
   messages in Room, then sends `PRIVATE_ACK`; the server deletes them.

### 9.6 Kicking a member

1. Admin taps *Remove* → `KICK_MEMBER`. In one transaction Server 2 deletes the membership and
   queues `MEMBER_REMOVED`.
2. Server 2 pushes `LEAGUES_CHANGED` to the removed user and the others.
3. The league server receives the packet, wipes the member's data, **closes their connections**,
   pushes `LEADERBOARD_CHANGED`.

---

## 10. Reliability: how nothing gets lost

| Problem | Mechanism |
|---|---|
| Server 2 is down when Server 1 has data | Packets stay in Server 1's **`outbox`** (PostgreSQL) until ACKed; Server 1's connection is re-established by Server 2's `PersistentConnection` |
| A league server is down when data arrives | Server 2's **`delivery_queue`** keeps it; the worker retries every 3 s and the queue drains after the league's next hello |
| ACK lost, packet re-sent | Every packet has a `packetId`; the league server records it in `processed_packets` in the same transaction, so a repeat is a no-op |
| Server 1 crashes mid-job | The day, its packets and the job-log entry are written in **one transaction**; the `Scheduler` re-checks `job_log` on start, so it neither repeats nor skips a job |
| Order of packets | One outbox / queue ordered by id; Server 2 uses one worker per league |
| League creation half-finished | Status `CREATING` → rolled back to `DELETING`; startup also discards leftovers |
| Deletion half-finished | `DELETING` state is retried by the reconcile loop every 30 s |
| League pod/process vanishes | Reconcile loop restarts it from the database record (same port, same token, same volume) |
| League server restarts | State is in H2 (written through) or a Kubernetes volume. It re-sends `LEAGUE_HELLO` and gets the member list back |
| Chat message sent twice (retry) | Client-generated ids; servers ignore duplicates; Room ignores duplicates |
| Private message while recipient offline | Held on the league server until `PRIVATE_ACK` |
| App loses connection | Connections re-open on next use; `changes()` ticks to reload; the main view retries every 5 s |

---

## 11. Security model

What exists:

- **Passwords:** BCrypt (cost 11); constant-time-ish login for unknown users.
- **Sessions:** random 256-bit tokens, only their **SHA-256** stored on the server, 30-day expiry,
  invalidated on logout. On the phone the token is **AES-GCM encrypted with an Android Keystore
  key**.
- **Server-to-server:** Server 2 proves itself to Server 1 with a **shared secret**
  (`SERVER_SECRET`); each league server proves itself to Server 2 with its **own per-league
  token** (stored in a Kubernetes Secret). Comparisons are constant-time. A server refuses to
  listen on a non-local address with the default or a short secret.
- **Authorization:** only an admin may decide requests, kick or delete; the league server accepts
  users only if Server 2 says they are members; a removed member's connections are cut.
- **Fair play:** other players' predictions are never sent before the lock; the lock time comes
  from the server's clock.
- **Input hygiene:** validated usernames/emails/passwords, league names, chat text length, goals
  range, frame size limit, Dockerfile-safe quoting of league names, one pending join request per
  user per league.
- **Kubernetes hardening:** no service-account token mounted, unprivileged container user.

What does **not** exist (by decision, see §15): **TLS**, rate limiting, brute-force protection,
push notifications.

---

## 12. Deployment and scripts

### 12.1 Local development

```
docker compose (PostgreSQL x2)  ──  scripts/start-db.sh
Server 1                        ──  scripts/server1.sh
Server 2                        ──  scripts/server2.sh          (leagues as local processes)
                                    scripts/server2.sh k8s      (leagues in k3s)
Android app                     ──  scripts/install-app.sh
```

### 12.2 Scripts

| Script | What it does |
|---|---|
| `scripts/env.sh` | Sourced by others: creates `config/secrets.env` on first use (with a random `SERVER_SECRET`) and exports it |
| `scripts/start-db.sh` | `docker compose up -d --wait`: both PostgreSQL containers |
| `scripts/server1.sh` | Builds and runs Server 1. With an API key: real data and schedule; `MATCH_SOURCE=mock` for the typed demo |
| `scripts/server2.sh [k8s]` | Builds Server 2 and the league server; runs Server 2 with process or Kubernetes launcher |
| `scripts/k8s-up.sh` | Starts **k3s** and a **registry** as Docker containers (`mpa-k3s`, `mpa-registry`, network `mpa-net`), writes `data/k3s.yaml`, builds and pushes the league base image. Safe to re-run |
| `scripts/k8s-env.sh` | Sourced: sets `LAUNCHER=kubernetes`, `KUBECONFIG`, `REGISTRY`, `LEAGUE_SERVER2_HOST` (the Docker network gateway, so pods can reach Server 2) and adds that address to Server 2's bind list |
| `scripts/k8s-down.sh [--delete]` | Stops k3s/registry, or removes them and their volumes |
| `scripts/k8s-test.sh` | Runs `KubernetesIT` against the real cluster |
| `scripts/install-app.sh` | Builds the debug APK, installs it on the emulator/phone and starts it |
| `scripts/phone-usb.sh` | For a real phone on USB: `adb reverse` for Server 2's port and all league ports, then installs with `serverHost=127.0.0.1` |
| `scripts/lan.sh server1\|server2\|app` | Runs Server 1, Server 2 or the app build addressed by this PC's LAN IP, to test with a phone on the same network |
| `scripts/vm-set-ip.sh` | On VM-B, after a DHCP address change: updates `config/server2.env` and restarts Server 2 (and k3s and the league pods if VM-B's own address changed) |
| `scripts/check-api.sh` | Checks the football-data.org key against all seven competitions |
| `scripts/restore-design.sh <name>` | Puts back a saved app design from `design-backups/` (read that folder's README first) |
| `scripts/reset.sh` | **Deletes everything** (databases, league data, k3s) after a confirmation |

Do not switch an existing database between process mode and k3s mode: a league's port and data
are bound to one of the two. Reset first.

### 12.3 Two-VM production layout (`deploy/vm/`)

```
 VM-A                               VM-B
 ┌───────────────────┐             ┌────────────────────────────────────────────┐
 │ Server 1  :7001   │◄───────────►│ Server 2 :7000                             │
 │ PostgreSQL (local)│  TCP        │ PostgreSQL (local) · registry :5065 (local)│
 │ systemd service   │             │ k3s ── league pods (NodePorts 30000-32767) │
 └───────────────────┘             │ systemd service                            │
                                   └────────────────────────────────────────────┘
```

- systemd units `matchpredict-server1` / `matchpredict-server2` with `Restart=always`, reading
  `config/secrets.env` plus a per-VM env file.
- Firewall: VM-A accepts 7001 only from VM-B. VM-B accepts 7000 and the NodePort range from clients,
  and 7000 from the pod network `10.42.0.0/16`. Databases and the registry listen on localhost.
- After changing the league server: rebuild and push the base image, restart Server 2 (it re-applies
  every league's Deployment).
- **Status:** set up on two VirtualBox VMs on 2026-12-21. The app works with a real phone when the
  PC is on that phone's own hotspot; on an earlier Wi-Fi hotspot the phone could not reach VM-B
  (see [`HANDOFF.md`](HANDOFF.md)). Restarting the VMs and
  `scripts/vm-set-ip.sh` work too.

---

## 13. Tests

`./gradlew build` runs everything (unit + end-to-end tests that need Docker, plus the debug APK).
On 2026-12-22: 52 tests, 0 failures, 1 skipped (`KubernetesIT`, needs `scripts/k8s-up.sh`).

| Test | Covers |
|---|---|
| `common`: `FrameCodecTest`, `ConnectionTest`, `ChatMessageTest` | Framing limits; requests, packets and pushes over a real connection; the chat message's JSON format and immutability |
| `league-server`: `ScoringRuleTest`, `RankingTest`, `AchievementRulesTest` | Points, shared ranks, every achievement's edge cases |
| `league-server`: `LeagueStoreTest` | Opening days, locking, scoring, duplicate packets, member removal, private messages, hidden predictions |
| `server1`: `ScheduleTest` | The 08:00 / 01:00 / 06:00 schedule, retries, catch-up after downtime (with a fake clock) |
| `server1`: `FootballDataMatchSourceTest` | Parsing responses, extra-time handling, rate limits (against imitation responses) |
| `server2`: `EndToEndTest` | Real Server 1 + Server 2 + league servers with a PostgreSQL Testcontainer: a whole match day, packets waiting for a downed league, late league creation, failed creation rollback, accounts and access rules, kick/leave/transfer, chats, impostors refused |
| `server2`: `KubernetesIT` | Real pods in k3s (opt-in with `K8S_IT=1`) |
| `server2`: `ThinDockerfileTest` | Safe quoting of league names |

There are no automated Android UI tests.

---

## 14. Configuration reference

Servers read **environment variables**; the scripts load `config/secrets.env` first.

| Variable | Default | Used by | Meaning |
|---|---|---|---|
| `SERVER_SECRET` | generated by scripts | Server 1, 2 | Shared secret; ≥16 chars required unless listening on loopback only |
| `FOOTBALL_API_KEY` | none | Server 1 | football-data.org key |
| `MATCH_SOURCE` | `football-data` if a key exists, else `mock` | Server 1 | |
| `SCHEDULE` | `on` (real) / `off` (mock) | Server 1 | Run the daily jobs automatically |
| `KICKOFF_DELAY_MINUTES` | `5` | Server 1 (mock) | First kickoff after "matches" |
| `BIND_ADDRESS` | `127.0.0.1` | all servers | Comma-separated list allowed |
| `SERVER1_PORT` / `SERVER2_PORT` | `7001` / `7000` | servers | |
| `SERVER1_HOST` | `127.0.0.1` | Server 2 | Where Server 1 is |
| `PUBLIC_HOST` | `10.0.2.2` | Server 2 | The host the app is told to use for league servers |
| `LAUNCHER` | `process` | Server 2 | `process` or `kubernetes` |
| `FIRST_LEAGUE_PORT` / `LAST_LEAGUE_PORT` | 32000–32099 (process), 30100–30119 (k8s) | Server 2 | League port range |
| `LAUNCH_TIMEOUT_SECONDS` | 30 (process), 150 (k8s) | Server 2 | How long to wait for a new league's hello |
| `LEAGUE_SERVER_LIB`, `LEAGUE_DATA_DIR` | `league-server/build/install/league-server/lib`, `data/leagues` | Server 2 (process) | |
| `REGISTRY`, `LEAGUE_BASE_IMAGE`, `K8S_NAMESPACE`, `LEAGUE_SERVER2_HOST`, `KUBECONFIG` | see `scripts/k8s-env.sh` | Server 2 (k8s) | `LEAGUE_SERVER2_HOST` is required |
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | local Docker DBs | Server 1, 2 | |
| `LEAGUE_ID`, `LEAGUE_TOKEN`, `LEAGUE_PORT` | required | League server | Set by the launcher |
| `LEAGUE_NAME`, `FOOTBALL_LEAGUES` | `?` | League server | Informational (printed at startup) |
| `DATA_DIR`, `SERVER2_HOST`, `SERVER2_PORT` | `/data`, `127.0.0.1`, `7000` | League server | |
| `PARENT_PID` | none | League server | Exit when this process exits (process mode) |

App build properties: `-PserverHost`, `-PserverPort`.

---

## 15. Known limits and sharp edges

From the handoff and from reading the code:

- **No TLS.** Passwords, tokens, secrets and chat travel in clear text. The `Transport` interface
  is where TLS would be added.
- **No rate limits** on login attempts, league creation or chat.
- **One handler thread per connection.** While Server 2 creates or deletes a league (up to minutes),
  that app's other requests on the same connection wait and may time out.
- **Pushes are written straight to sockets;** a stalled client could slow pushes to others (global
  chat is on its own thread to limit this).
- **Global and league chat are live-only;** nobody sees messages sent while they were offline.
  There are **no push notifications**; private messages arrive next time the app connects.
- **A league holds only one match day at a time.** A new `MATCHES` packet replaces the current one;
  predictions are wiped when scoring.
- **Joining a league server needs Server 2 reachable** (token validation goes through it).
- **Deleted leagues' images** remain in the local registry; the disk grows slowly.
- **Development database passwords** are in `docker-compose.yml`.
- **Mixing modes:** don't reuse a database across process mode and k3s mode.
- **Not yet verified:** kick/leave/transfer admin on a device (only covered by automated tests), an
  extra-time match against the `regularTime` logic on live data, and the USB method on a physical
  phone. Confirmed on the two VMs with a real phone: the app itself, VM restarts and a full
  automatic day.

---

## 16. Glossary

| Term | Meaning |
|---|---|
| **League** | A private group of players who share a leaderboard, following one or more competitions |
| **Competition** | CL, EL, UECL, PL, PD, BL1 or SA (football-data.org codes) |
| **Match day** | The set of matches on one calendar date (Europe/Skopje) for the competitions a league follows |
| **Lock** | The moment (first kickoff of the league's matches that day) after which predictions can't change |
| **Voided match** | Postponed, cancelled, suspended or unsettled by the deadline; it counts for nothing |
| **Envelope** | The JSON object inside every frame (`type`, `requestId`, `packetId`, `payload`) |
| **Request / Packet / Push** | Answered message / acknowledged-and-idempotent message / fire-and-forget message |
| **Outbox / delivery queue** | Database tables holding packets until the receiver ACKs them (Server 1 / Server 2) |
| **Reconcile** | Server 2's periodic loop that repairs league servers and finishes deletions |
| **Thin Dockerfile** | A 5-line Dockerfile on top of the shared base image, one per league |
| **NodePort** | A Kubernetes Service type that opens a fixed port on the node; here equal to the league's port |
| **Attachment** | The "who is on this connection" slot of a `Connection` |
