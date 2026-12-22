# MatchPredict: A File-by-File Guide

What every file and class in this project is for. For the design see
[`Final_Plan_Football_Prediction_System.md`](Final_Plan_Football_Prediction_System.md); for how a
scenario flows through the system see [`SYSTEM_OVERVIEW.md`](SYSTEM_OVERVIEW.md). This guide
answers a different question: *"I am looking at file X. What is it?"*

## 1. The big picture

MatchPredict is a football score-prediction game. Players join private **leagues**, predict the
score of each day's matches before kickoff, and earn points (3 for the exact score, 1 for the
right outcome, 0 otherwise, always judged on the 90-minute score). There is a leaderboard,
14 achievements and chat.

It is five Gradle modules. Four are Java programs that talk to each other over raw TCP with
length-prefixed JSON messages; the fifth is the Android app.

```
                      football-data.org
                             │
                       ┌─────▼─────┐   MATCHES / RESULTS packets    ┌───────────┐
                       │  Server 1 │ ─────────────────────────────► │           │
                       │  (7001)   │ ◄───────────────────────────── │  Server 2 │
                       │ PostgreSQL│   ADD_LEAGUE, SEND_TODAY…      │  (7000)   │
                       └───────────┘                                │ PostgreSQL│
                                                                    └─┬───────┬─┘
                                    packets, members, token checks    │       │ accounts, leagues,
                                                                      │       │ join requests, global chat
                                                       ┌──────────────▼┐      │
                                                       │ League server │      │
                                                       │ one per league│      │
                                                       │ H2 file       │      │
                                                       └──────┬────────┘      │
                                                              │ predictions,  │
                                                              │ leaderboard,  │
                                                              │ chat          │
                                                          ┌───▼───────────────▼──┐
                                                          │    Android app       │
                                                          └──────────────────────┘
```

| Module | Role in one sentence |
|---|---|
| `common` | The shared language: message types, data classes, framing and connection code. Used by every other module, including the app. |
| `server1` | Knows about football: fetches the day's matches and results and delivers them reliably. |
| `server2` | The front door: accounts, sessions, leagues, join requests, global chat; starts and supervises one league server per league; relays packets from Server 1. |
| `league-server` | One process (or Kubernetes pod) per league: stores predictions, scores matches, builds the leaderboard, awards achievements, handles league and private chat. |
| `client-android` | The phone app. |

**Three ideas that explain most of the code**

1. **One protocol everywhere.** Every connection, whatever the two ends, carries `Envelope`
   objects (type + optional request id + optional packet id + JSON payload). Message kinds are
   *requests* (expect an answer), *pushes* (fire and forget) and *packets* (must be acknowledged,
   safe to resend).
2. **Nothing is lost.** Server 1 and Server 2 keep an *outbox* / *delivery queue* in PostgreSQL;
   a packet leaves it only after the receiver acknowledges it. Receivers remember processed
   packet ids so a resend changes nothing.
3. **Server 2 owns identity.** League servers and the app never see passwords. The app logs in
   to Server 2, gets a token, and shows that token to a league server, which asks Server 2
   "whose token is this?".

---

## 2. Root of the repository

| File | What it is |
|---|---|
| `README.md` | Entry document: module table, how to run, configuration variables, rules the plan left open, known limits. |
| `settings.gradle` | Declares the five modules (`common`, `server1`, `server2`, `league-server`, `client-android`) and where Gradle looks for libraries. |
| `build.gradle` | Root build file: UTF-8 for all Java, JUnit 5 for all tests. |
| `gradle.properties` | Gradle/Android build switches. |
| `gradle/libs.versions.toml` | The version catalog: one place listing every library and its version (Jackson, HikariCP, Flyway, PostgreSQL, H2, BCrypt, JUnit, Testcontainers, fabric8 Kubernetes client, docker-java, Room, Material, …). |
| `gradle/wrapper/…`, `gradlew`, `gradlew.bat` | The Gradle wrapper, so `./gradlew` works without installing Gradle. |
| `docker-compose.yml` | Starts the two PostgreSQL containers (Server 1's on 5433, Server 2's on 5434), mirroring the two-VM production layout. Development passwords, localhost only. |
| `.gitignore` | Keeps `config/secrets.env`, build output, `data/` and similar out of Git. |
| `.mcp.json` | Local tooling config for the IDE's MCP connection; not part of the application. |
| `.idea/…` | IntelliJ project settings. |
| `config/secrets.env.example` | Template for the git-ignored `config/secrets.env` (`SERVER_SECRET`, `FOOTBALL_API_KEY`, …). |
| `design-backups/navy-60-30-10/` | A saved copy of the Android `res/` folder in an earlier visual design (navy 60-30-10 colours), with its own README. `scripts/restore-design.sh` copies it back; the README lists the one fix needed afterwards. |

---

## 3. `common`: the shared language

Plain Java 17 so the Android app can use it too. Package `com.matchpredict.common`.

### 3.1 `config`

| Class | Purpose |
|---|---|
| `Env` | Reads environment variables with defaults: `get(name, fallback)`, `getInt`, and `require` (fails if missing). Every server's configuration goes through it. |
| `Secrets` | Handles the secret that Server 1 and Server 2 share. `server(bindAddresses)` reads `SERVER_SECRET` and refuses the weak built-in development secret when a server is reachable from other machines. `matches` compares two secrets in constant time (no timing leaks). |

### 3.2 `protocol`: what is said

| Class | Purpose |
|---|---|
| `Envelope` | The JSON body of every frame: `type`, `requestId` (for request/reply), `packetId` (for acknowledged packets), `payload`. |
| `FrameCodec` | Writes/reads one frame on a stream: 4-byte big-endian length, then UTF-8 JSON. Rejects frames over 1 MiB or cut off mid-way. |
| `Json` | The single shared Jackson `ObjectMapper` plus helpers `tree`, `read`, `write`. |
| `MessageType` | String constants for every message in the system, grouped by direction: replies (`RESPONSE`, `ERROR`, `ACK`); client→Server 2 (`REGISTER`, `LOGIN`, `AUTH`, `CREATE_LEAGUE`, `JOIN_LEAGUE`, `KICK_MEMBER`, `SEND_GLOBAL` …); Server 2→client pushes (`GLOBAL_MESSAGE`, `LEAGUES_CHANGED` …); client→league server (`GET_DAY`, `SAVE_PREDICTIONS`, `LEADERBOARD`, `SEND_PRIVATE`, `PRIVATE_ACK` …); league server→client pushes (`DAY_CHANGED`, `LEADERBOARD_CHANGED`, `LEAGUE_MESSAGE` …); Server 2↔Server 1 (`SERVER2_HELLO`, `ADD_LEAGUE`, `REMOVE_LEAGUE`, `SEND_TODAY`); league server→Server 2 (`LEAGUE_HELLO`, `VALIDATE_TOKEN`); acknowledged packets (`MATCHES`, `RESULTS`, `MEMBERS`, `MEMBER_REMOVED`). |
| `ErrorCode` | Machine-readable error codes (`WRONG_CREDENTIALS`, `USERNAME_TAKEN`, `NOT_ADMIN`, `LOCKED`, `INVALID_PREDICTION`, `ADMIN_CANNOT_LEAVE` …). The app maps each to a translated text in `strings.xml`. |
| `Competition` | The seven supported competitions and their football-data.org codes: CL, PL, SA, PD (La Liga), BL1, EL, UECL; plus the `ALL` list. |
| `Achievement` | The 14 achievement codes in display order: First Steps, Bullseye, Sharpshooter, Oracle, Hat-trick, Perfect Day, On Fire, Unstoppable, Regular, Veteran, Century, Day Winner, Climber, Top of the Table. |
| `ChatRules` | Limits shared by servers and app: max text 1000 characters, max id 64; `clean` trims text (null if unsendable), `validId` checks message ids. |

### 3.3 `net`: how it is said

| Class | Purpose |
|---|---|
| `Transport` | Interface: "send an Envelope, receive an Envelope, close". The only thing the rest of the code knows about the wire, so TCP could be replaced. |
| `TcpTransport` | The TCP implementation using `FrameCodec` over a socket. |
| `MessageHandler` | Interface a server implements to handle an incoming request, push or packet. Its return value becomes the reply; for a packet, returning normally sends the ACK. |
| `Connection` | The workhorse: two-way messaging over one transport. A reader thread completes waiting requests and ACKs; incoming messages are handled one at a time, in order, on a second thread (so a handler can itself wait for a reply). Offers `request`, `sendPacket` (waits for ACK, safe to repeat), `push`, `onClose`, and an `attachment` slot where a server remembers who is on the other end. |
| `SocketServer` | The accept loop shared by all three servers; can listen on several addresses on one port; tracks open connections. |
| `PersistentConnection` | A server-to-server connection that reconnects with backoff and runs a "hello" step after every connect. Used by Server 2→Server 1 and league server→Server 2. |
| `ServiceException` | An expected failure carrying an `ErrorCode`; sent to the other side as an `ERROR` reply. |

### 3.4 `dto`: the data that travels

All are data holders serialized as JSON. Most have public fields; `ChatMessage` and
`ChatMessageList` are immutable, with getters. Grouped by purpose.

| Group | Classes |
|---|---|
| Accounts | `RegisterRequest` (username, email, password), `LoginRequest`, `Session` (token, userId, username), `TokenRequest` (the token that authenticates a connection), `ValidateTokenRequest` (league server asks Server 2 who a token belongs to), `ErrorBody` (code + message) |
| Leagues | `CreateLeagueRequest` (name, competitions), `LeagueInfo` (id, name, admin flag, join code for admins only, competitions, and the host/port of that league's server), `LeagueList`, `LeagueRef` (just a league id), `JoinRequest` (join code), `JoinReply`, `PendingRequest` / `PendingList` (join requests an admin must decide), `Decision` (accept/decline a request) |
| Members | `Member` (id, name), `MemberList` (plus admin id), `MemberRef` (league + user, used for kick/leave/remove) |
| Matches (Server 1 → leagues) | `Match` (id, competition, teams, kickoff), `MatchesPacket` (a day's matches for one league), `MatchResult` (90-minute score or *voided*), `ResultsPacket`, `IdList` |
| Predictions & day view | `Prediction`, `SavePredictionsRequest`, `PlayerPrediction` (another player's guess, sent only after the lock), `DayMatch` (one match as one player sees it: mine, others', result), `DayView` (the whole day: lock time, server clock, locked/scored flags, matches) |
| Leaderboard & achievements | `Leaderboard`, `LeaderboardEntry` (rank, points, exact scores), `AchievementList`, `AchievementEntry` (one achievement and who holds it), `AchievementHolder` (user and date earned) |
| Chat | `ChatMessage` (immutable; the client supplies id, text and recipient, the server fills in sender and time), `ChatMessageList` (held private messages, fetched in pages) |
| Server handshakes | `ServerHello` (Server 2 proves itself to Server 1 with the shared secret), `LeagueHello` (a league server announces its id and token to Server 2), `LeagueRegistration` (Server 2 tells Server 1 a league and its competitions) |

### 3.5 Tests (`common/src/test`)

| Test | Checks |
|---|---|
| `FrameCodecTest` | Frames round-trip in order; impossible lengths and truncated frames are rejected. |
| `ConnectionTest` | Request/reply and errors; a packet is acknowledged only when handled and can be resent; waiting calls fail when the connection drops. |
| `ChatMessageTest` | JSON round trip, stable wire format, immutability. |

---

## 4. `server1`: matches and results

Port 7001, PostgreSQL on 5433. Package `com.matchpredict.server1`. Main class `Server1Main`.

| File | Purpose |
|---|---|
| `Server1Main` | Entry point. Reads the environment, picks the match source (real data if `FOOTBALL_API_KEY` is set, otherwise mock; `MATCH_SOURCE` overrides), starts Server 1 and, for demos, a console with commands `matches`, `results [scores…]`, `list`, `quit`. With real data the schedule runs by itself. |
| `Server1` | The service. Accepts Server 2 (after `SERVER2_HELLO` with the shared secret), handles `ADD_LEAGUE`, `REMOVE_LEAGUE`, `SEND_TODAY`. Publishes matches and results, builds **one packet per league** containing only that league's competitions, and `deliver()`s queued packets in order, keeping each until Server 2 acknowledges it. Exposes `publishMatches`, `publishResults` (real, or typed by hand), `openMatches`, `undeliveredPackets`. Also gives a league created mid-day today's matches. |
| `Scheduler` | Decides what is due by comparing the clock with the job log, so jobs missed while the server was off are caught up. 08:00 fetch today's matches; 01:00 next day fetch results, retrying every 30 minutes until 06:00, after which the unsettled matches are voided. Time zone Europe/Skopje. |
| `MatchSource` | Interface: `fetchMatches(date, competitions)` and `fetchResults(matches)`. |
| `MatchDay` | Record: one date's fetched matches and the competitions asked for. |
| `Database` | All Server 1 persistence: stores a match day with its packets and finished job in one transaction, the **outbox** of undelivered packets, the **job log**, and closing a day (queue results, mark sent). |
| `LeagueRepository` | The leagues registered by Server 2 and which competitions each follows (so only wanted competitions are fetched). |
| `football/FootballDataMatchSource` | Real data from the football-data.org v4 API within its rate limit. Asks neighbouring UTC days because the API filters by UTC date; counts only the 90-minute score (not extra time or penalties); voids postponed/cancelled matches; `check()` reports which competitions the key can read. |
| `mock/MockMatchSource` | Invented fixtures and random scores so a whole match day can be played in minutes (first kickoff after `KICKOFF_DELAY_MINUTES`). |
| `resources/db/server1/V1__init.sql` | Flyway migration: tables `leagues`, `subscriptions`. |
| `resources/db/server1/V2__schedule.sql` | Flyway migration: `job_log`, `match_days`, `outbox`. |
| `test/ScheduleTest` | Daily jobs against a real database with a controllable clock: fetch once across restarts, wait until 06:00 then void, catch up after downtime, retry when the API is down. |
| `test/football/FootballDataMatchSourceTest` | Against a local stand-in for football-data.org: Skopje date selection, 90-minute counting, leftover mock days, refused requests. |

---

## 5. `server2`: accounts, leagues, orchestration

Port 7000, PostgreSQL on 5434. Package `com.matchpredict.server2`. Main class `Server2Main`.

| File | Purpose |
|---|---|
| `Server2Main` | Entry point. Builds the `Config` from the environment and chooses the launcher: `process` (default) or `kubernetes` (via `LAUNCHER`, cluster found through `KUBECONFIG`). |
| `Server2` | The core. Its nested `Config` holds all settings. Handles every client message (register, login, auth, create/join league, pending requests, decide, members, kick, leave, transfer admin, delete league, global chat), league-server messages (`LEAGUE_HELLO`, `VALIDATE_TOKEN`) and packets from Server 1 (stored before being acknowledged). Keeps session info per connection, pushes change notifications (`LEAGUES_CHANGED`, `JOIN_REQUESTS_CHANGED`), generates join codes (32^6 combinations) and picks free league ports. A **reconcile loop** every 30 s restarts vanished league servers and retries unfinished deletions. Deleting a league is staged: mark `DELETING` → remove deployment, volume, Server 1 records → remove the row. Global chat is live only, never stored. |
| `AccountService` | Registration, login and sessions. Validates names/emails/passwords, hashes passwords with BCrypt, stores only a *hash* of each session token, and does a dummy hash check for unknown users so failures take equally long. |
| `LeagueRepository` | SQL for leagues, members, join requests and the delivery queue. Creating a league stores it as `CREATING` with its admin as first member; removing a member and queueing the news for the league server happen in one transaction; admin-only actions are enforced here with row locks. Records: `League`, `Decided`, `QueuedPacket`. |
| `DeliveryService` | For each connected league server, sends its queued packets oldest first on one thread per league; a packet leaves the queue only after an ACK. |
| `LeagueLauncher` | Interface for "run one server per league": `create`, `restart`, `isRunning`, `isPortFree`, `remove`, `shutdown`; `LeagueSpec` record carries id, name, competitions, port and token. |
| `ProcessLeagueLauncher` | Development launcher: each league is a local Java process with its own port and data folder (it dies when Server 2 dies). |
| `KubernetesLeagueLauncher` | Production launcher. For each league builds a thin image, pushes it to the registry, and applies a **Deployment** (one replica, so two pods never open the same database), a **PersistentVolumeClaim** (`/data`), a **Secret** with the league token, and a **NodePort Service**; waits until the pod is ready. Pods keep running if Server 2 stops. Nested `Settings` holds registry, base image, namespace, storage size. |
| `ThinDockerfile` | Generates the per-league Dockerfile: the shared base image plus this league's settings; `quote` makes sure a user-chosen league name cannot break out of its line. |
| `Sql` | Tiny JDBC helpers (`list`, `update`, row mapper and work interfaces). |
| `resources/db/server2/V1__init.sql` | Flyway: `users`, `sessions`, `leagues`, `league_members`, `join_requests`, `delivery_queue`. |
| `resources/db/server2/V2__orchestration.sql` | Flyway: per-league `token` column and the extra league status `DELETING`. |
| `test/EndToEndTest` | All three servers on real sockets with real PostgreSQL (Testcontainers): a whole match day; packets waiting for a league server that is down. |
| `test/KubernetesIT` | Real league pods in a k3s cluster; skipped unless the cluster is up (`scripts/k8s-test.sh`). |
| `test/ThinDockerfileTest` | The Dockerfile only adds league settings; a hostile league name cannot escape. |

---

## 6. `league-server`: one league

One instance per league; settings come only from environment variables (`LEAGUE_ID`,
`LEAGUE_TOKEN`, `LEAGUE_PORT`, `SERVER2_HOST`, `DATA_DIR`, …). Storage is an H2 file in the
league's data folder. Package `com.matchpredict.league`.

| File | Purpose |
|---|---|
| `LeagueServerMain` | Entry point. Reads the environment and starts the server. When started as a local process it watches `PARENT_PID` and exits if Server 2 is gone. |
| `LeagueServer` | Connects to Server 2 (`LEAGUE_HELLO` with its token, receiving the member list), accepts packets from Server 2 (`MEMBERS`, `MATCHES`, `RESULTS`, `MEMBER_REMOVED`) and serves clients. A client must first `AUTH`; the server asks Server 2 `VALIDATE_TOKEN` because Server 2 owns sessions. Client requests: `GET_DAY`, `SAVE_PREDICTIONS`, `LEADERBOARD`, `ACHIEVEMENTS`, `SEND_LEAGUE`, `SEND_PRIVATE`, `PENDING_PRIVATE`, `PRIVATE_ACK`. It builds chat messages itself so the sender and time are never taken from the client, and pushes `DAY_CHANGED` / `LEADERBOARD_CHANGED` to connected players. |
| `LeagueStore` | All state of the league in H2. Tables: `members`, `match_day`, `day_matches`, `predictions`, `processed_packets`, `settled_days`, `achievements`, `private_messages`. Every change is one transaction. Key behaviours: a new day locks at the *earliest* kickoff; others' predictions are hidden until the lock; saving predictions is all-or-nothing; scoring happens once (guarded by the packet id), deletes the predictions, ignores voided matches; achievements keep the first date earned; a removed member loses all progress; private messages are held until the recipient's device acknowledges them. |
| `ScoringRule` | Points for one match: 3 exact, 1 correct outcome, else 0. |
| `Ranking` | Orders players by points, then exact scores; ties share a rank (1, 2, 2, 4) and are sorted alphabetically. |
| `AchievementRules` | Settles one matchday: updates each player's running totals (point streaks, matchday streak, exact scores, matches played) and returns which achievements hold. Encodes the edge-case rules (an unpredicted match breaks streaks; tied top scorers all win Day Winner, but only above 0 points). Nested `Player` is the running-totals holder. |
| `test/ScoringRuleTest` | The scoring table. |
| `test/RankingTest` | Order and shared ranks. |
| `test/AchievementRulesTest` | Streaks, Perfect Day, exact scores, seven-day run, tied winners, climbing. |
| `test/LeagueStoreTest` | Locking, hidden predictions, all-or-nothing save, score-once, repeats, persistence after reopening, achievements, removed members, held private messages. |

---

## 7. `client-android`: the app

Package `com.matchpredict.app`, Java, `minSdk 26`, `targetSdk 37`. The server address is baked in
at build time (`SERVER_HOST`, default `10.0.2.2` = the PC as seen from the emulator; override with
`-PserverHost=<ip>`); debug builds can change it on the login screen. Permissions: `INTERNET`, `ACCESS_LOCAL_NETWORK`.

### 7.1 Application and data layer

| File | Purpose |
|---|---|
| `MatchPredictApp` | The `Application` class; creates the single `Repository` for the whole app and remembers the server address chosen in a debug build. |
| `data/Repository` | **All talking to the servers.** Holds one connection to Server 2 and one per league server, reopening them when needed. Methods map one-to-one to server operations: register/login/logout, my leagues, create/join, pending requests, decide, members, kick, transfer admin, leave, delete, day, save predictions, leaderboard, achievements, chat send/receive/ack. Blocking work runs through `run(task, callback)` on a background thread. Exposes `changes()` (ticks when a server pushes a change) and `loggedOut()`. |
| `data/TokenStore` | Keeps the session token encrypted with a key held in the Android Keystore. |
| `data/ChatDatabase` | The Room (SQLite) database holding chat history on the phone. |
| `data/ChatDao` | Room queries: insert a message (a duplicate is stored once), list a chat's messages, list private chats with their latest message. |
| `data/StoredMessage` | The Room table row for one message (owner user, chat key, sender, id, text, time). The phone holds the only lasting copy of history. |
| `data/ChatKey` | Identifies a chat: global, a league's public room, or a private chat with one person in a league. |
| `data/PrivateChat` | One entry in the chat list: peer, latest text and time. |

### 7.2 Screens and logic (`ui`)

| File | Purpose |
|---|---|
| `BaseActivity` | Parent of all activities: gives access to the repository, sets the layout keeping it clear of system bars and keyboard, asks for the local-network permission, `restartAt` clears the back stack. |
| `LoginActivity`, `RegisterActivity` | The two entry screens. Submit through `SubmitViewModel`. In debug builds the login screen has a *Server address (testing)* field. |
| `SubmitViewModel` | Holds one form submission's state (busy / done / error) so it survives rotation. |
| `MainActivity` | The shell: content area plus a bottom navigation of four tabs (Leaderboard, Predict, League, Chat). |
| `MainViewModel` | The shared state for the tabs: my leagues, selected league's leaderboard, achievements and match day, pending requests. Reloads whenever the repository reports a change and retries while a server is unreachable; keeps typed-but-unsaved scores (`drafts`). |
| `LeaderboardFragment` | Tab 1: standings and an Achievements sub-tab. |
| `PredictFragment` | Tab 2: the day's matches, score inputs, countdown to the lock (using the server's clock), save, and—after the lock—others' predictions and results. |
| `LeagueFragment` | Tab 3: create a league, join with a code, see your join codes, accept/decline requests, log out. |
| `ChatFragment` | Tab 4: league dropdown, then the list of chats (global, league room, private ones) and a member picker for a new private chat. |
| `ConversationActivity` | One chat: history from the phone, input box, Send. Reconnects while open; reuses a message id on retry so nothing posts twice. |
| `CreateLeagueActivity` | The league creation form: name and competition checkboxes. |
| `LeagueDetailsActivity` | Members of a league, leaving it, and admin actions (kick, transfer admin, delete) with confirmation. |
| `LeaguePicker` | The league dropdown shared by the Leaderboard, Predict and Chat tabs. |
| `AchievementTexts` | Maps an achievement code to its title and description strings. |
| `Texts` | Turns exceptions/error codes into user-readable strings; shows/hides text views; competition names. |

### 7.3 Resources (`src/main`)

| Path | Purpose |
|---|---|
| `AndroidManifest.xml` | Declares the app, permissions and the six activities. |
| `res/layout/activity_*.xml` | Screen layouts: `main`, `login`, `register`, `create_league`, `league_details`, `conversation`. |
| `res/layout/fragment_*.xml` | Tab layouts: `leaderboard`, `predict`, `league`, `chat`. |
| `res/layout/item_*.xml` | List-row layouts: `match`, `rank`, `member`, `request`, `achievement`, `chat`, `message`, `code`, `dropdown`. |
| `res/layout/view_league_picker.xml` | The reusable league dropdown. |
| `res/menu/bottom_nav.xml` | The four bottom tabs. |
| `res/values/strings.xml` | All texts (including error and achievement texts). |
| `res/values/colors.xml`, `themes.xml` | Colour palette and the app theme ("glass" design: dark navy background, translucent panels, yellow accent). |
| `res/color/box_stroke.xml` | Colour selector for box outlines. |
| `res/drawable/ic_*.xml` | Vector icons: back, chat, launcher, leaderboard, league, predict, settings. |
| `res/drawable/area.xml`, `field.xml`, `dropdown_popup.xml`, `nav_bar.xml`, `screen_bg.xml` | Shapes and backgrounds for panels, input fields, the dropdown popup, the bottom bar and the screen. |
| `build.gradle` | Android module build: SDK levels, `SERVER_HOST`/`SERVER_PORT` build config, dependencies (`common`, Material, Room, RecyclerView, lifecycle). |

---

## 8. Scripts (`scripts/`)

| Script | Purpose |
|---|---|
| `env.sh` | Sourced by the others: loads `config/secrets.env` (creating it, with a generated secret, on first use). |
| `start-db.sh` | Starts both PostgreSQL containers and waits until ready. |
| `server1.sh`, `server2.sh` | Run Server 1 / Server 2 (`server2.sh k8s` uses Kubernetes). |
| `install-app.sh` | Builds the app and installs it on the emulator or phone. |
| `check-api.sh` | Tests whether the football-data.org key can read the competitions. |
| `k8s-up.sh`, `k8s-down.sh`, `k8s-env.sh`, `k8s-test.sh` | Start/stop the local k3s cluster and image registry in Docker, set the environment Server 2 needs, and run the real-pod tests. |
| `phone-usb.sh` | Builds and installs for a real phone over USB (`adb reverse`). |
| `lan.sh` | Runs the system addressed by LAN IP, for testing with a phone over Wi-Fi. |
| `vm-set-ip.sh` | Run on VM-B when DHCP changed an address: updates `config/server2.env` and restarts what depends on it. |
| `reset.sh` | Deletes **all** local data (databases, league data, cluster). |
| `restore-design.sh` | Restores a saved UI design from `design-backups/`. |

## 9. Deployment (`deploy/`)

| File | Purpose |
|---|---|
| `league-base/Dockerfile` | The shared base image of every league (Java 21 JRE, non-root user `league`, the league-server libraries, `/data`). |
| `k3s/registries.yaml` | Tells k3s to trust the local image registry. |
| `vm/README.md` | The two-VM deployment: Server 1 on VM-A; Server 2, k3s, registry and league servers on VM-B. |
| `vm/server1.service`, `vm/server2.service` | systemd units that start the servers at boot. |
| `vm/server1.env.example`, `vm/server2.env.example` | Environment templates for those units. |

## 10. Documentation (`docs/`)

| File | Purpose |
|---|---|
| `PROJECT_GUIDE.md` | This document. |
| `Final_Plan_Football_Prediction_System.md` | The agreed design. |
| `SYSTEM_OVERVIEW.md` / `.mk.md` | A guided tour of how the parts talk, in English and Macedonian. |
| `SETUP_GUIDE.md` | Step-by-step setup, including a real phone. |
| `VM_TEST_GUIDE.md` | Testing on two Ubuntu VMs. |
| `HANDOFF.md` | Current state and remaining work. |
| `PRESENTATION_STUDY_GUIDE.md` / `.docx` | Study guide for the presentation: code walkthroughs with line numbers, demo plan, Q&A. The `.docx` has the same text. |
| `PRESENTATION_QA.mk.md` | Presentation questions and answers (Macedonian). |
| `wireframes/*.drawio`, `prompt.txt` | Screen wireframes (general layout, leaderboard, league create/join, creation form, chat) and the original project brief. |

---

## 11. Tracing one feature through the code

**A player saves a prediction.** `PredictFragment.save` → `Repository.savePredictions` → the
league server's `LeagueServer.handleClient` (`SAVE_PREDICTIONS`) → `LeagueStore` (rejects it if
locked, saves all or none) → the fresh day goes back to the player. Only a player's very first save
also pushes `LEADERBOARD_CHANGED`, because it earns First Steps.

**Results arrive.** `Scheduler` (01:00) → `Server1.close` → `Database` outbox → `Server1.deliver`
→ Server 2 stores it in `delivery_queue` and acknowledges → `DeliveryService` sends it to the
league server → `LeagueStore` scores with `ScoringRule`, `AchievementRules` and `Ranking` →
`DAY_CHANGED` + `LEADERBOARD_CHANGED` → the app reloads through `MainViewModel`.

**Someone creates a league.** `CreateLeagueActivity` → `Repository.createLeague` →
`Server2.createLeague` → `LeagueRepository` row in `CREATING` → Server 1 gets `ADD_LEAGUE` →
`LeagueLauncher.create` (process or Kubernetes) → the new league server says `LEAGUE_HELLO` →
Server 1 gets `SEND_TODAY` → status `ACTIVE`.
