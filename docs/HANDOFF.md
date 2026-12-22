# Handoff, 2026-12-02

## Latest: two-VM test, 2026-12-21

This section is newer than the rest of the file and replaces it where they disagree.

**Setup:** VirtualBox VMs `VM-A` (Server 1) and `VM-B` (Server 2, k3s), set up with
[`VM_TEST_GUIDE.md`](VM_TEST_GUIDE.md), addresses from DHCP, both bridged to the PC's Wi-Fi card
(`wlp3s0`), Promiscuous Mode *Allow All*. Server 2 connected to Server 1 and listened on 7000.

**Open problem:** the phone cannot reach VM-B (`Host unreachable`), while the PC can. The app did
connect once, then failed after logging out. The phone got no ARP reply for the VMs. The likely
cause, not proven, is Wi-Fi bridging on the hotspot; promiscuous mode did not fix it. The user
wants the phone to connect **directly** to VM-B (no port forwarding through the PC).

**Next to try:**
1. Make the app phone the hotspot (needs mobile data), connect the PC to it, restart the VMs,
   run `scripts/vm-set-ip.sh` on VM-B and type VM-B's address into the app.
2. Or cable the PC to a router, bridge the VMs to `enp2s0`, phone on that router's Wi-Fi.
3. Or give VM-B its own USB Wi-Fi or Ethernet adapter.

After a subnet change, also allow the new subnet to port 7001 in VM-A's firewall (guide 9.1).

**Changed, not committed:** *Server address (testing)* field on the login screen of debug builds,
`scripts/vm-set-ip.sh`, DHCP instructions in `VM_TEST_GUIDE.md`. The app builds and the field
saves the address; `vm-set-ip.sh` has not been confirmed to work on a VM. The working tree also
holds earlier uncommitted changes. `deploy/vm/README.md` still says the VMs need fixed addresses.
A backup from before these changes is `../MatchPredict-backup-20261221-1401.tar.gz` (contains
secrets; do not share).

## Where to start

| Read | For |
|---|---|
| [`Final_Plan_Football_Prediction_System.md`](Final_Plan_Football_Prediction_System.md) | The agreed design. Its "nothing has been built yet" status line is out of date |
| [`../README.md`](../README.md) | Modules, commands, environment variables, known limits |
| [`SETUP_GUIDE.md`](SETUP_GUIDE.md) | Step-by-step setup, including a real Android phone |
| [`../deploy/vm/README.md`](../deploy/vm/README.md) | The two-VM deployment |

## State

- Branch `main`, everything committed and pushed to GitHub (as of 2026-12-14).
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

1. **API key: checked 2026-12-14**, `CL`, `PL`, `SA` all `OK`. Still to do: run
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
