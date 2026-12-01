# MatchPredict (prototype)

A football score prediction game: Android app plus three kinds of Java server, talking
length-prefixed JSON over raw TCP. The full design is in
[`docs/Final_Plan_Football_Prediction_System.md`](docs/Final_Plan_Football_Prediction_System.md).

## Modules

| Module | What it is | Port |
|---|---|---|
| `common` | Protocol, messages, connections (Java 17, shared with Android) | |
| `server1` | Matches and results (mock data for now), PostgreSQL on 5433 | 7001 |
| `server2` | Accounts, leagues, joining, packet relay, PostgreSQL on 5434 | 7000 |
| `league-server` | One process per league, H2 storage in `data/leagues/` | 32000-32099 |
| `client-android` | The app | |

## Requirements

JDK 21, Docker, the Android SDK (path in `local.properties`) and an emulator.

## Run it

In three terminals, from the project folder:

```sh
scripts/start-db.sh        # once; the databases keep running
scripts/server1.sh         # terminal 1 (has a console)
scripts/server2.sh         # terminal 2
scripts/install-app.sh     # terminal 3, with the emulator running
```

## Demo walkthrough

1. In the app, register **ana**. In the League tab create a league and note its join code.
2. Log out (bottom of the League tab), register **ben**, and join with the code.
3. Log out, log in as **ana**, and accept the request in the League tab.
4. In the Server 1 console type `matches`. Predictions lock at the first kickoff,
   5 minutes later (`KICKOFF_DELAY_MINUTES` changes this).
5. Enter predictions in the Predict tab for ana, then for ben.
6. After the countdown the fields become read-only and others' predictions appear.
7. Type `results` for random scores, or give them yourself in `list` order, for example
   `results 2:1 0:0 x 1:3` (`x` = postponed).
8. The Leaderboard tab updates.

`results` may also be typed before the lock if you do not want to wait.

## Tests

```sh
./gradlew build    # unit tests, the end-to-end test (needs Docker) and the debug APK
```

## Configuration

Servers read environment variables; the defaults work on one PC.

| Variable | Default | Used by |
|---|---|---|
| `BIND_ADDRESS` | `127.0.0.1` | all servers |
| `SERVER1_PORT` / `SERVER2_PORT` | `7001` / `7000` | servers |
| `SERVER1_HOST` | `127.0.0.1` | Server 2 |
| `PUBLIC_HOST` | `10.0.2.2` | Server 2: league server address given to the app |
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | local Docker databases | Server 1 and 2 |
| `KICKOFF_DELAY_MINUTES` | `5` | Server 1 mock data |

**Real phone on the same network:** start Server 2 with `BIND_ADDRESS=0.0.0.0 PUBLIC_HOST=<PC IP>`
and build the app with `./gradlew :client-android:installDebug -PserverHost=<PC IP>`.
Only do this on a network you trust (see below).

## Prototype limits

Not built yet: Docker/k3s deployment of league servers, the football-data.org client, the
08:00/01:00/06:00 scheduler, chat, achievements, kick/leave/transfer/delete.

Known shortcuts:

- No TLS: passwords and tokens travel unencrypted.
- Servers do not authenticate each other: anything that can reach Server 1 or Server 2 can
  pose as a server. This needs fixing before the ports are open to others.
- Server 1 keeps the open match day and unsent packets in memory, so restarting it loses them.
- There is no limit on login attempts or on the number of leagues.
