# Final Plan: Football Prediction System

**Status:** the original design, since implemented. Kept as the design record; for the system as built
(for example seven competitions instead of three) see [`SYSTEM_OVERVIEW.md`](SYSTEM_OVERVIEW.md).
**Language:** Java everywhere (servers and Android client). Raw TCP sockets. PostgreSQL. Docker + Kubernetes (k3s).
**Time zone:** Europe/Skopje for all schedules and match-day boundaries.

---

## 1. Confirmed decisions

| # | Topic | Decision |
|---|---|---|
| 1 | Client platform | Android only, native Java |
| 2 | Transport | Raw TCP `ServerSocket` / `Socket`. Each message is length-prefixed JSON. The transport sits behind one interface so it can be swapped for WebSocket later. |
| 3 | Client to league | After joining, the client connects directly to the league server. Server 2 only provides the address. |
| 4 | Chats | Three kinds: **Global** (all users of the app, hosted by Server 2), **League public** (per league, on the league server), **Private 1-to-1** (only between members of the same league, via the league server). |
| 5 | Scoring | Exact score = **3 points**. Correct outcome but wrong score = **1 point**. Anything else = 0. Only the 90-minute score counts. |
| 5a | Draws | If the player predicted a draw and the real result is a draw with a different score, the player gets **1 point**. |
| 6 | Prediction lock | All of a league's predictions for the day lock at the earliest kickoff among that league's matches that day. |
| 7 | Achievements | The 14-achievement list in section 9 is approved. |
| 8 | Hosting | VM-A: Server 1. VM-B: Server 2, k3s (single-node Kubernetes), local Docker registry, all league servers. |
| 9 | Per-league Dockerfile | "Thin" Dockerfile: it starts from one shared league-server base image and only sets the league name, id and subscribed football leagues. |
| 10 | Database | PostgreSQL (Server 1 and Server 2). |
| 11 | Time zone | Europe/Skopje |
| 12 | Persistence | League data survives restarts (persistent volume per league). |
| 13 | Chat storage | Chat history lives only on each user's device (Android Room). Servers keep no permanent chat history. |
| 14 | Extra tables | `league_members` and `join_requests` on Server 2 approved. |
| 15 | Late league creation | A league created after 08:00 receives today's matches immediately. |
| 16 | Delivery | Packets are queued and retried until the receiver acknowledges them. |
| 17 | Admin rights | Admin can kick members, delete the league and transfer admin. Members can leave. |
| 18 | Football leagues | Multi-select: UCL, Premier League, Serie A (at least one). |
| 19 | Join area | Inline: code text field plus a Join button. |
| 20 | Security | No TLS for now. Simple session token. Passwords hashed with BCrypt. Architecture leaves room to add TLS later. |
| 21 | UI | Missing screens are designed by me in the style of the wireframes. Leaderboard is the default tab after login. |
| 22 | Language and theme | English. All text in `strings.xml`, all colors and fonts in one theme file, so both can be changed later. |

Resolved by your answers to the last round:

- **Late league creation (B):** the league gets that day's matches for display only. Predictions are locked if the first kickoff has already passed.
- **Offline chat (C):** private messages are held on the league server only until the recipient's device receives them, then deleted. Global and League public chats are live-only.
- **Network (E):** phones and emulators can reach VM-B's IP and the NodePort range 30000-32767. VMs have fixed IPs.

---

## 2. Architecture

```
 football-data.org API
        | HTTPS, 08:00 and 01:00 (Skopje)
 +------v-------+  TCP  +----------------+  TCP  +----------------------+
 |  Server 1    |<----->|   Server 2     |<----->|  League server (1 pod |
 |  matches and |       |  accounts,     |       |  per league, own      |
 |  results     |       |  leagues, k8s, |       |  volume, own port)    |
 |  VM-A        |       |  relay, global |       |  VM-B / k3s           |
 +--------------+       |  chat   VM-B   |       +-----------^-----------+
                        +-------^--------+                   |
                                | TCP                        | TCP (direct)
                        +-------+----------------------------+---+
                        |              Android client            |
                        +----------------------------------------+
```

### Connections

- Server 2 holds a persistent connection to Server 1 and reconnects automatically.
- Each league server holds a persistent connection to Server 2 (for packets, membership changes and token validation) and reconnects automatically.
- The client holds one connection to Server 2 (accounts, league management, global chat, join requests) and one connection per joined league server (leaderboard, predictions, achievements, league and private chat).

### Wire protocol

- Frame: 4-byte big-endian length, then a UTF-8 JSON body.
- Envelope: `{ "type": "...", "requestId": "...", "payload": { ... } }`.
- Server-to-server packets also carry `packetId`. The receiver replies with `ACK(packetId)` and ignores duplicates, so retries are safe.
- Every message type and DTO lives in the shared `common` module, so all parts use one definition.

### Technology (all Java)

| Area | Choice |
|---|---|
| Build | Gradle multi-project: `common`, `server1`, `server2`, `league-server`, `client-android` |
| Java | 21 for servers, Android-compatible level for the client |
| Sockets | `java.net` with a thread-per-connection or virtual-thread model |
| JSON | Jackson |
| Database access | JDBC + HikariCP (PostgreSQL), Flyway for schema migrations |
| Passwords | BCrypt |
| Scheduling | `ScheduledExecutorService` with the `Europe/Skopje` zone |
| API calls | `java.net.http.HttpClient` to football-data.org |
| Docker and k8s from Java | `fabric8 kubernetes-client`, `docker-java` (image build and push) |
| League storage | Embedded H2 database file on the persistent volume |
| Android | Material Components, `BottomNavigationView`, `RecyclerView`, ViewModel/LiveData, Room for chat |
| Tests | JUnit 5, Testcontainers (PostgreSQL), k3s for integration tests |

---

## 3. Server 1: matches and results (VM-A)

**Database (as specified):**

- `leagues(id, name)`: active leagues.
- `subscriptions(league_id, football_league)`: which football leagues each league follows.

**Small addition for approval (see section 12):** `job_log(job_date, job_type, status)` so a restart does not repeat or skip a scheduled job.

**08:00 job (match day fetch):**

1. Read distinct subscribed football leagues from the database.
2. Call football-data.org once per competition (PL, CL, SA) for today's matches, converting UTC kickoff times to Skopje time.
3. For each league, build one `MATCHES` packet containing only its subscribed competitions.
4. Send the packets to Server 2.

**01:00 job (results fetch):**

1. Fetch the previous day's finished matches.
2. Build one `RESULTS` packet per league (90-minute score only).
3. Send to Server 2.
4. If some matches are not finished, retry every 30 minutes until 06:00 and send what is available. Postponed or cancelled matches are marked as such.

**Other behavior:**

- Socket endpoint for Server 2 to add and remove leagues and subscriptions, and to request "send today's matches for league X now" (late creation).
- Retry with backoff if Server 2 is unreachable. Unacknowledged packets are rebuilt and resent.
- Before building, I will check that the Champions League, Premier League and Serie A are available on your football-data.org plan, and respect its rate limit.

---

## 4. Server 2: gateway and orchestrator (VM-B)

**Database tables:**

| Table | Purpose |
|---|---|
| `users` | id, username, email, password hash |
| `leagues` | id, name, admin user, join code, football leagues, host:port, status |
| `league_members` | league id, user id, joined at (approved extra table) |
| `join_requests` | id, league id, user id, status, created at (approved extra table) |
| `delivery_queue` | packets waiting for acknowledgement from league servers (needed for decision 16) |
| `sessions` | session tokens (needed for the simple session token in decision 20) |

`delivery_queue` and `sessions` are new in this plan and are listed for your approval in section 12.

**Jobs:**

1. **Accounts.** Register (username, email, password) and login (username, password). Returns a session token.
2. **Create league:**
   1. Validate the request (name, at least one football league).
   2. Generate league id and join code.
   3. Register the league and its subscriptions on Server 1.
   4. Generate the thin Dockerfile and build the image.
   5. Create the Kubernetes Deployment, PersistentVolumeClaim and NodePort Service.
   6. Wait for the pod to become ready, then mark the league active.
   7. Ask Server 1 to send today's matches (display only if kickoff has passed).
   8. If any step fails, roll back everything created so far.
3. **Join flow:** user enters the code, a pending request is created, the admin is notified. The admin accepts or declines in the League tab. On accept, Server 2 adds the member, tells the league server, and gives the user the league server address.
4. **Relay:** receive `MATCHES` and `RESULTS` from Server 1, store them in `delivery_queue`, forward to the right league server, and remove them only after an acknowledgement. Packets for a league server that is down are retried when it reconnects.
5. **Global chat:** relay Global chat messages live to all connected clients.
6. **Admin actions:** kick member, delete league (removes the pod, volume, Server 1 records), transfer admin. Members can leave.
7. **Kubernetes management:** keep league deployments healthy and the NodePort range allocation (30000-32767).

**Not included:** the global league ranking feature, as you decided.

---

## 5. League server (one container per league)

**Thin Dockerfile example (generated per league):**

```dockerfile
FROM registry.local/league-server-base:1.0
ENV LEAGUE_ID=42
ENV LEAGUE_NAME="Friends UCL"
ENV FOOTBALL_LEAGUES="CL,PL"
VOLUME /data
CMD ["java", "-jar", "/app/league-server.jar"]
```

The code is identical for every league. Only these settings differ.

**State, stored in H2 on `/data` (survives restarts):**

- Members and leaderboard totals.
- Today's matches and the current predictions (deleted after scoring).
- Achievement counters per member, and earned achievements with dates.
- Private messages waiting for an offline recipient (deleted on delivery).

**Behavior:**

- **On `MATCHES`:** store the matches, open predictions, set the lock time to the earliest kickoff.
- **Predictions:** accept and edit until the lock time, then reject. Predictions of other players are not shown until the lock time passes.
- **On `RESULTS`:** score each prediction with the `ScoringRule` class (3 / 1 / 0), update the leaderboard, evaluate achievements, delete that day's predictions, and push updates to connected clients. Postponed or cancelled matches void their predictions (0 points).
- **Chat:** League public room (live-only) and private 1-to-1 rooms. Both users must be members of the league. Private messages for an offline user are held until delivered.
- **Auth:** the client presents its session token, and the league server validates it through Server 2.
- **Changing scoring later:** to count extra time, only `ScoringRule` changes.

---

## 6. Android client

### Shell (from `general_layout`)

A main content area with a bottom bar of four buttons: **2 Leaderboard**, **3 Predict**, **4 League**, **5 Chat**. **Leaderboard opens by default after login.**

### Screens

| Screen | Layout |
|---|---|
| **Registration** | Username, email, password, Register button, link to Login. |
| **Login** | Username, password, Login button, link to Register. |
| **Leaderboard** (wireframe) | Area 1: league dropdown. Area 6: ranking list (rank, name, points). Design addition: two sub-tabs under the dropdown, **Standings** and **Achievements**. |
| **Achievements** (new) | List of the selected league's achievements. Each shows its description, and who earned it and when. |
| **Predict** (new, same shell) | League dropdown on top. Below, today's matches with two number fields (home : away) per match. A banner shows the lock countdown. A Save button saves all predictions. After lock, fields become read-only. If there are no matches, an empty-state message is shown. |
| **League tab** (wireframe) | Area 1: "Create league", opens the form. Area 6: inline code field plus Join button. Area 7: pending join requests with Accept and Decline. |
| **League creation form** (wireframe) | League name field, multi-select list of football leagues (UCL, Premier League, Serie A), Create button. |
| **Chat tab** (wireframe) | Area 1: dropdown to choose the league. Area 6: list of chats: Global chat, the league's public chat, and private chats. A "New private chat" button lists members of the selected league. |
| **Conversation** (new) | Message list, input field, Send button, back arrow. History comes from the device. |
| **League details** (new) | Reached from a gear icon next to the league dropdown on the Leaderboard tab: member list and Leave. For admins: kick, transfer admin, delete league. |

### Client behavior

- All text from `strings.xml`. All colors and fonts from one theme file. Dark Material theme to match the wireframes.
- Room (SQLite) stores chat history per chat on the device.
- Reconnects automatically. Shows a clear message when a server is unreachable.
- Session token stored securely on the device so the user stays logged in.

---

## 7. Scoring rules (exact)

For each match, using the 90-minute score:

| Case | Points |
|---|---|
| Predicted score equals the real score | 3 |
| Score differs, but the predicted outcome (home win / draw / away win) equals the real outcome | 1 |
| Otherwise | 0 |

Examples: predicted 3:1, real 2:1: 1 point. Predicted 2:2, real 1:1: 1 point. Predicted 1:1, real 1:1: 3 points. Predicted 2:0, real 0:1: 0 points.

---

## 8. Prediction lifecycle

1. 08:00: Server 1 fetches the day's matches and sends a packet per league.
2. Server 2 relays it. The league server opens predictions.
3. Players enter scores until the earliest kickoff of that league's matches.
4. Predictions lock.
5. 01:00 next day: Server 1 fetches results (retries until 06:00 if needed) and sends them.
6. The league server scores, updates the leaderboard, awards achievements, deletes the predictions, and notifies clients.

---

## 9. Approved achievements

Achievements are per league. Each stores the date earned and the player.

| Achievement | Condition |
|---|---|
| First Steps | Submit your first prediction |
| Bullseye | First exact score |
| Sharpshooter | 5 exact scores in total |
| Oracle | 25 exact scores in total |
| Hat-trick | 3 exact scores on the same matchday |
| Perfect Day | At least 1 point on every match of a matchday (minimum 3 matches) |
| On Fire | 5 matches in a row with at least 1 point |
| Unstoppable | 10 matches in a row with at least 1 point |
| Regular | Predict on 7 consecutive matchdays |
| Veteran | Predict 50 matches |
| Century | Reach 100 points |
| Day Winner | Highest points on a matchday (minimum 2 players) |
| Climber | Rise 3 or more places in one matchday |
| Top of the Table | Be #1 after at least 3 matchdays |

---

## 10. Deployment

| Machine | Runs |
|---|---|
| **VM-A** | Server 1 and its PostgreSQL |
| **VM-B** | Server 2 and its PostgreSQL, k3s, local Docker registry, league-server base image, all league pods |

- Fixed IPs for both VMs.
- Each league: one Deployment, one PersistentVolumeClaim mounted at `/data`, one NodePort Service (30000-32767).
- Firewall opens only the ports the system needs.
- Configuration (IPs, ports, API key, time zone) comes from config files or environment variables, never hard-coded.

---

## 11. Build order

1. **`common` module:** protocol, DTOs, framing, ACK/retry helpers.
2. **Server 2 accounts:** PostgreSQL, registration, login, session tokens, with a minimal test client.
3. **Server 1:** scheduler, mock API first, then football-data.org, packet building.
4. **League server standalone:** predictions, scoring, leaderboard, H2 storage, tested without Docker.
5. **Server 2 orchestration:** thin Dockerfile generation, image build, k3s deployment, volume, NodePort, rollback.
6. **End-to-end packet flow:** Server 1 to Server 2 to league servers, with the delivery queue and late-creation delivery.
7. **Join and membership:** codes, requests, approvals, kick, leave, transfer, delete.
8. **Chat:** Global, League public, Private with store-and-forward.
9. **Achievements.**
10. **Android client:** shell and navigation first, then each screen in the order of the steps above, then polish.
11. **Failure testing:** pod restart (data survives), VM reboot, Server 1 offline at 08:00 or 01:00, league server down during a packet, duplicate packets, creation rollback.

Each step ends with tests and a working demo before the next one starts.

---

## 12. Items for your approval

These are small additions that I introduced and that you have not explicitly approved yet:

1. **Server 1 `job_log` table** to track which scheduled jobs ran.
2. **Server 2 `delivery_queue` and `sessions` tables** (the queue follows from decision 16, the sessions from decision 20).
3. **Design decisions from the previous plan** that you did not object to, which I will treat as approved unless you say otherwise: H2 for league storage, persistent connections with auto-reconnect, results retry every 30 minutes until 06:00, voided predictions for postponed or cancelled matches, NodePort addressing, API plan check before building.
4. **League details screen** with the gear icon on the Leaderboard tab (needed for Leave, kick, transfer and delete, which have no place in the wireframes).

No other questions are open. Once you approve (or edit) section 12, I will start with step 1.
