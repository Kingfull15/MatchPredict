# Handoff, updated 2026-12-22

## Latest: two-VM test, 2026-12-21

**Setup:** VirtualBox VMs `VM-A` (Server 1) and `VM-B` (Server 2, k3s), set up with
[`VM_TEST_GUIDE.md`](VM_TEST_GUIDE.md), addresses from DHCP, both bridged to the PC's Wi-Fi card
(`wlp3s0`), Promiscuous Mode *Allow All*. Server 2 connected to Server 1 and listened on 7000.

**Working setup (reported by the user, 2026-12-22):** put a SIM card in the test phone, turn on its
hotspot and connect the PC to it. The app then worked perfectly. The user
also confirmed `vm-set-ip.sh`, restarting the VMs and a full automatic day (matches and results on
the schedule). Not tried yet: kick, leave and transfer admin.

**After switching networks:** restart the VMs, run `scripts/vm-set-ip.sh` on VM-B and type VM-B's
address into the app.

**Earlier problem:** on the previous Wi-Fi hotspot the phone could not reach VM-B (`Host
unreachable`, no ARP reply), while the PC could. The likely cause, not proven, is Wi-Fi bridging
on that hotspot; promiscuous mode did not fix it. If the phone's hotspot is not available, untested
alternatives are cabling the PC to a router and bridging the VMs to `enp2s0`, or giving VM-B its
own USB network adapter.

After a subnet change, also allow the new subnet to port 7001 in VM-A's firewall (guide 9.1).

**Added for this test:** *Server address (testing)* field on the login screen of debug builds,
`scripts/vm-set-ip.sh`, DHCP instructions in `VM_TEST_GUIDE.md`. All of it works.
A backup from before these changes is `../MatchPredict-backup-20261221-1401.tar.gz` (contains
secrets; do not share).

## Where to start

| Read | For |
|---|---|
| [`Final_Plan_Football_Prediction_System.md`](Final_Plan_Football_Prediction_System.md) | The original design |
| [`../README.md`](../README.md) | Modules, commands, environment variables, known limits |
| [`SETUP_GUIDE.md`](SETUP_GUIDE.md) | Step-by-step setup, including a real Android phone |
| [`VM_TEST_GUIDE.md`](VM_TEST_GUIDE.md) | Testing on two VMs, step by step (DHCP) |
| [`../deploy/vm/README.md`](../deploy/vm/README.md) | The two-VM deployment with fixed addresses |
| [`SYSTEM_OVERVIEW.md`](SYSTEM_OVERVIEW.md) (`.mk.md` in Macedonian) | How the system works |
| [`PROJECT_GUIDE.md`](PROJECT_GUIDE.md) | What each file is for |
| [`PRESENTATION_STUDY_GUIDE.md`](PRESENTATION_STUDY_GUIDE.md), [`PRESENTATION_QA.mk.md`](PRESENTATION_QA.mk.md) | Presentation preparation |

## State

- `./gradlew test` on 2026-12-22: 52 tests, 0 failures, 1 skipped (`KubernetesIT`, which needs the
  cluster). `KubernetesIT` last passed on 2026-12-02 with `scripts/k8s-test.sh`.
- Containers are stopped: `mpa-k3s`, `mpa-registry` and both database containers.
- `data/leagues/` holds eight older process-mode leagues (1 to 6, 8 and 9).
- `config/secrets.env` (git-ignored) has a `FOOTBALL_API_KEY`, checked against the live API on
  2026-12-14.

## Decisions from the user

- Build on MatchPredict's own code. Ignore the sibling folder `../Matchpredict_Final`.
- Develop Kubernetes with k3s in Docker on this PC.
- Add shared-secret authentication between servers.
- Achievement edge-case rules as listed in the README ("Rules the plan left open"). One rule was
  added without asking, and reported: Top of the Table needs at least 1 point.
- The section 12 additions in the plan were treated as approved (stated to the user).

## Done on 2026-12-02

| Area | What |
|---|---|
| Repository | `.gitignore` `data/` became `/data/`; it had been hiding the app's `data` package (`Repository.java`, `TokenStore.java`) |
| Server 1 | football-data.org client, 08:00 / 01:00 / 06:00 scheduler with catch-up, `job_log`, persisted match days and outbox (migration V2) |
| Server 2 | Kubernetes launcher (thin Dockerfile, build, push, Deployment, volume, Secret, NodePort, rollback), reconcile loop, kick / leave / transfer / delete, global chat, per-league tokens (migration V2) |
| League server | League and private chat with offline holding, 14 achievements, member removal |
| Android | Achievements sub-tab, League details screen, Chat tab and conversation screen, Room history |
| Deployment | `deploy/` (base image, k3s registry config, VM guide and systemd units), `scripts/k8s-*.sh`, `scripts/phone-usb.sh`, `scripts/check-api.sh` |
| Docs | README rewritten, setup guide written |

## Done since then

| Date | What |
|---|---|
| 2026-12-14 | La Liga, Bundesliga, Europa League and Conference League added (EL and UECL give no matches on the free API plan and are skipped) |
| By 2026-12-22 | New "glass" app design (the old one is in `design-backups/`); chat messages made immutable with a new `ChatMessageTest`; `scripts/lan.sh`; the VM test additions above; the project guide and presentation documents |
| 2026-12-22 | Clean-up on branch `cleanup-leftovers`: unused `MEMBER_LIST` request, unused fields, method, colours, ids and one library entry removed; all documents checked against the code |

## Verified, and not verified

Verified on the emulator with k3s: register, create league, join and accept, predict, score,
achievements, private and global chat, league details screen, delete league. A saved prediction
survived a pod restart and a k3s node restart. The USB method (`adb reverse`) worked on the
emulator for install, register, create league and leaderboard.

On a real phone with the two VMs (reported by the user): the app over the phone's hotspot,
`vm-set-ip.sh`, restarting the VMs, and a full automatic day.

Covered by automated tests only: kick, leave, transfer admin.

## Still to do

In suggested order:

1. **Kick, leave and transfer admin** on the phone: the only app features not tried by hand.
2. **Extra time:** compare a real match decided after extra time with its 90-minute score (the
   `regularTime` field is only tested against imitation responses).
3. **Upgrade check:** start the existing databases and old leagues with
   `scripts/server2.sh` and confirm standings survive.
4. **Phone to servers on the PC itself, without VMs:** no test recorded on a physical phone, by USB
   (setup guide section 5) or over the network (section 6).

Note: because the key is now set, `scripts/server1.sh` uses real data and the schedule by
default. For the typed `matches` / `results` demo use `MATCH_SOURCE=mock scripts/server1.sh`.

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
