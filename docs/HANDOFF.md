# Handoff, 2026-12-02

## Where to start

| Read | For |
|---|---|
| [`Final_Plan_Football_Prediction_System.md`](Final_Plan_Football_Prediction_System.md) | The agreed design. Its "nothing has been built yet" status line is out of date |
| [`../README.md`](../README.md) | Modules, commands, environment variables, known limits |
| [`SETUP_GUIDE.md`](SETUP_GUIDE.md) | Step-by-step setup, including a real Android phone |
| [`../deploy/vm/README.md`](../deploy/vm/README.md) | The two-VM deployment |

## State

- Branch `master`. The only commit is `4a1580d` (first prototype). **Everything since is
  uncommitted**, including many new files. The user has not asked for a commit yet.
- `.idea/gradle.xml` and `.idea/misc.xml` were already modified before this work.
- `./gradlew test`: 48 tests, 0 failures, 1 skipped (`KubernetesIT`, which needs the cluster).
  `KubernetesIT` passed with `scripts/k8s-test.sh` during this session; the later edits did not
  touch the Kubernetes launcher.
- Containers are stopped: `mpa-k3s`, `mpa-registry` and both database containers.
- `data/leagues/league-1..3` are the user's older process-mode leagues. Their databases have
  not yet been started with the new code.
- `config/secrets.env` (git-ignored) now has a value for `FOOTBALL_API_KEY`. It has **not been
  checked** against the live API.

## Decisions from the user

- Build on MatchPredict's own code. Ignore the sibling folder `../Matchpredict_Final`.
- Develop Kubernetes with k3s in Docker on this PC.
- Add shared-secret authentication between servers.
- Achievement edge-case rules as listed in the README ("Rules the plan left open"). One rule was
  added without asking, and reported: Top of the Table needs at least 1 point.
- The section 12 additions in the plan were treated as approved (stated to the user).

## Done this session

| Area | What |
|---|---|
| Repository | `.gitignore` `data/` became `/data/`; it had been hiding the app's `data` package (`Repository.java`, `TokenStore.java`) |
| Server 1 | football-data.org client, 08:00 / 01:00 / 06:00 scheduler with catch-up, `job_log`, persisted match days and outbox (migration V2) |
| Server 2 | Kubernetes launcher (thin Dockerfile, build, push, Deployment, volume, Secret, NodePort, rollback), reconcile loop, kick / leave / transfer / delete, global chat, per-league tokens (migration V2) |
| League server | League and private chat with offline holding, 14 achievements, member removal |
| Android | Achievements sub-tab, League details screen, Chat tab and conversation screen, Room history |
| Deployment | `deploy/` (base image, k3s registry config, VM guide and systemd units), `scripts/k8s-*.sh`, `scripts/phone-usb.sh`, `scripts/check-api.sh` |
| Docs | README rewritten, setup guide written |

## Verified, and not verified

Verified on the emulator with k3s: register, create league, join and accept, predict, score,
achievements, private and global chat, league details screen, delete league. A saved prediction
survived a pod restart and a k3s node restart. The USB method (`adb reverse`) worked on the
emulator for install, register, create league and leaderboard.

Covered by automated tests only: kick, leave, transfer admin.

## Still to do

In suggested order:

1. **Check the API key:** `scripts/check-api.sh`. `CL`, `PL`, `SA` should say `OK`. Then run
   Server 1 on real data over at least one 08:00 and 01:00 cycle, and compare a match decided
   after extra time with its 90-minute score (the `regularTime` field is only tested against
   imitation responses).
2. **Test on a real phone** (setup guide, sections 4 to 7). Tap through kick, leave and
   transfer admin there.
3. **Upgrade check:** start the existing databases and old leagues with
   `scripts/server2.sh` and confirm standings survive.
4. **Two VMs:** follow `deploy/vm/README.md`. Never run. Check the k3s install flags, the
   firewall rules, and a reboot of each VM (plan section 11).
5. **Wi-Fi setup** (guide section 6). Untested.
6. **Commit**, when the user asks.

Note: because the key is now set, `scripts/server1.sh` uses real data and the schedule by
default. For the typed `matches` / `results` demo use `MATCH_SOURCE=mock scripts/server1.sh`.
The setup guide's section 7 assumes no key.

## Known weaknesses

| Weakness | Effect |
|---|---|
| No TLS (per the plan) | Passwords, tokens, secrets and chat travel unencrypted |
| No rate limits | Unlimited login attempts, league creation and chat messages |
| One handler thread per connection | While a league is being created or deleted, other requests on that app's Server 2 connection wait, and may time out and show "Cannot reach the server" briefly |
| Chat and update pushes are written directly to sockets | One stalled client could delay pushes to others |
| Deleted leagues' images stay in the registry | Disk use grows slowly on the registry |
| Development database passwords in `docker-compose.yml` | Change before real use |
| No automated Android UI tests | App behaviour is checked by hand |
| Public chats are live only, no push notifications | By design: messages arrive only while the app is connected |

## Quick commands

```sh
scripts/start-db.sh
MATCH_SOURCE=mock scripts/server1.sh
scripts/server2.sh                 # or: scripts/k8s-up.sh && scripts/server2.sh k8s
scripts/install-app.sh             # emulator; for a USB phone see the setup guide
./gradlew build
scripts/k8s-test.sh                # needs scripts/k8s-up.sh
```

For a USB phone start Server 2 with `PUBLIC_HOST=127.0.0.1`, then run `scripts/phone-usb.sh`.
