# MatchPredict setup guide

From nothing to the app running on a real Android test phone. Commands are for Linux and are
run from the project folder.

- [1. What you need](#1-what-you-need)
- [2. Prepare the PC](#2-prepare-the-pc)
- [3. Start the servers](#3-start-the-servers)
- [4. Prepare the phone](#4-prepare-the-phone)
- [5. Install the app over USB (recommended)](#5-install-the-app-over-usb-recommended)
- [6. Or: connect the phone over Wi-Fi](#6-or-connect-the-phone-over-wi-fi)
- [7. Play a test match day](#7-play-a-test-match-day)
- [8. Use real match data](#8-use-real-match-data)
- [9. Stop, restart, reset](#9-stop-restart-reset)
- [10. Deploy on two VMs](#10-deploy-on-two-vms)
- [11. Troubleshooting](#11-troubleshooting)

**What has been tested:** the PC setup with mock data and with k3s; the football-data.org key
against the live API; and a physical phone, with the servers on two VMs and the PC on **the phone's
own hotspot** (see [`VM_TEST_GUIDE.md`](VM_TEST_GUIDE.md)), including a full automatic day. **Not yet tested:** the USB method on a
physical phone (it worked with an emulator standing in), section 6 exactly as written, and kick,
leave and transfer admin on a phone.

## 1. What you need

| Item | Notes |
|---|---|
| Linux PC | About 8 GB RAM free is comfortable |
| JDK 21 | `java -version` must show 21 |
| Docker with the compose plugin | `docker compose version` works without `sudo` |
| Android SDK | Platform **API 37** and **Platform-Tools** |
| Android phone | **Android 8.0 or newer**, and a USB data cable |
| Internet | The first build downloads Gradle, libraries and Docker images |
| football-data.org API key | Only for real matches (section 8) |

On Ubuntu:

```sh
sudo apt install openjdk-21-jdk docker.io docker-compose-v2
sudo usermod -aG docker "$USER"      # then log out and back in
```

For the Android SDK, install Android Studio (or use IntelliJ IDEA with the Android plugin),
open **SDK Manager**, and install *Android API 37* under SDK Platforms and
*Android SDK Platform-Tools* under SDK Tools.

## 2. Prepare the PC

1. Tell the build where the Android SDK is. `local.properties` in the project folder needs:

   ```properties
   sdk.dir=/home/YOUR_USER/Android/Sdk
   ```

2. Build and test everything once:

   ```sh
   ./gradlew build
   ```

   It should end with `BUILD SUCCESSFUL`. Docker must be running, because the tests start
   temporary databases.

3. Optional, so you can type `adb` directly:

   ```sh
   echo 'export PATH="$PATH:$HOME/Android/Sdk/platform-tools"' >> ~/.bashrc
   source ~/.bashrc
   ```

## 3. Start the servers

The system has two main servers, plus one small server per league. Server 2 starts the league
servers itself.

**Once:** start the two databases. They keep running in the background.

```sh
scripts/start-db.sh
```

The first script that needs it creates `config/secrets.env`, which holds the secret shared by
the servers. It is ignored by git. Do not share it.

**Terminal 1, Server 1** (matches and results):

```sh
scripts/server1.sh
```

Leave it open; you can type commands into it. With an API key in `config/secrets.env` it uses real
data and the daily schedule. For the typed demo in section 7 start it as
`MATCH_SOURCE=mock scripts/server1.sh`.

**Terminal 2, Server 2.** Choose how league servers run:

| Mode | Commands | When |
|---|---|---|
| Local processes | `PUBLIC_HOST=127.0.0.1 scripts/server2.sh` | Simplest |
| Kubernetes (k3s in Docker) | `scripts/k8s-up.sh` once, then `PUBLIC_HOST=127.0.0.1 scripts/server2.sh k8s` | Matches your plan |

`PUBLIC_HOST` is the address the app is told to use for league servers. `127.0.0.1` is right
for a phone on USB. For Wi-Fi see section 6. For the emulator leave `PUBLIC_HOST` out.

Pick one mode and stay with it. A league created in one mode does not move to the other. To
switch, reset first (section 9).

Server 2 is ready when it prints `Server 2 listening on port 7000`. Shortly after, you should
also see `Connected to Server 1`.

## 4. Prepare the phone

1. **Settings → About phone**, tap **Build number** seven times. (On some brands it is under
   *Software information*.)
2. **Settings → System → Developer options**, turn on **USB debugging**.
3. Connect the phone with the cable. On the phone, accept **Allow USB debugging?** and tick
   *Always allow from this computer*.
4. Check that the PC sees it:

   ```sh
   ~/Android/Sdk/platform-tools/adb devices
   ```

   The phone must be listed as `device`. For `unauthorized` or `no permissions`, see
   section 11.

## 5. Install the app over USB (recommended)

The phone talks to your PC through the cable. You need no Wi-Fi setup or firewall changes, and
nothing is exposed to your network.

With both servers running (Server 2 with `PUBLIC_HOST=127.0.0.1`), in **terminal 3**:

```sh
scripts/phone-usb.sh
```

It forwards the server ports through the cable, builds the app, installs it and opens it.
The forwarding takes a little while.

- If the phone asks to let MatchPredict find **nearby devices** (newer Android), tap **Allow**.
- Keep the cable connected while testing.
- After unplugging, rebooting the phone or restarting `adb`, run `scripts/phone-usb.sh` again.
- If an emulator is also running, choose the phone first:
  `export ANDROID_SERIAL=<serial from adb devices>`.

## 6. Or: connect the phone over Wi-Fi

Use this to test without a cable, or with several phones at once.

> There is no TLS: passwords and chat travel unencrypted. Use only a network you trust, never
> public Wi-Fi.

> **If the phone cannot reach the PC on your Wi-Fi,** use the phone's own hotspot: put a SIM card in
> it, turn on its hotspot and connect the PC to that. This is the setup that worked with a real phone.

`scripts/lan.sh server1`, `scripts/lan.sh server2` and `scripts/lan.sh app` do steps 2 and 4 for
local processes with the detected address. The steps by hand:

1. Put the PC and the phone on the same network. Find the PC's address (the number after
   `src`), for example `192.168.1.50`:

   ```sh
   ip route get 1.1.1.1
   ```

2. Start Server 2 listening on the network, replacing the address with yours.

   Local processes:

   ```sh
   BIND_ADDRESS=0.0.0.0 PUBLIC_HOST=192.168.1.50 scripts/server2.sh
   ```

   Kubernetes: the league ports are fixed when the cluster is created. If you already created
   it for local use, it must be deleted first, **which erases the standings, predictions and
   achievements of every k3s league**:

   ```sh
   scripts/k8s-down.sh --delete                  # only if a cluster already exists
   NODE_BIND=0.0.0.0 scripts/k8s-up.sh
   BIND_ADDRESS=0.0.0.0 PUBLIC_HOST=192.168.1.50 scripts/server2.sh k8s
   ```

3. If the PC has a firewall (`sudo ufw status`), allow your network. Adjust the range to match
   your address:

   ```sh
   sudo ufw allow from 192.168.1.0/24 to any port 7000,32000:32099,30100:30119 proto tcp
   ```

4. Build the app with the PC's address built in, and install it.

   With the cable connected once:

   ```sh
   ./gradlew :client-android:installDebug -PserverHost=192.168.1.50
   ```

   Without a cable, build the file, copy it to the phone, open it there and allow installing
   from that source:

   ```sh
   ./gradlew :client-android:assembleDebug -PserverHost=192.168.1.50
   # file: client-android/build/outputs/apk/debug/client-android-debug.apk
   ```

5. Open MatchPredict and allow **nearby devices** if asked.

If the PC's address changes, restart Server 2 with the new `PUBLIC_HOST`, log out in the app and type
the new address in **Server address (testing)** on the login screen (debug builds, which these
commands make). Reserving a fixed address in your router avoids this.

## 7. Play a test match day

This uses mock data: start Server 1 with `MATCH_SOURCE=mock scripts/server1.sh`. (Without an API key,
mock is already the default.)

1. In the app, **register** a first user, for example `ana`.
2. **League** tab → **Create league**. Enter a name, tick the football leagues, tap **Create**.
   With k3s this takes longer than with processes.
3. Note the join code shown in the League tab.
4. Add a second player. Use a second phone, or the emulator, or log out (bottom of the League
   tab) and register `ben` on the same phone. Enter the code and tap **Join**.
5. As `ana`, accept the request in the League tab.
6. In the **Server 1 terminal** type:

   ```
   matches
   ```

   It lists the matches with numbers. Predictions lock at the first kickoff, 5 minutes later.
   For more time start Server 1 as
   `MATCH_SOURCE=mock KICKOFF_DELAY_MINUTES=30 scripts/server1.sh`.
7. Enter scores in the **Predict** tab and tap **Save**, for both players.
8. After the lock, the fields are read-only and you can see the others' predictions.
9. In the Server 1 terminal type `results` for random scores. To choose them, give one score for
   **every** match in the listed order, for example with six matches:

   ```
   results 2:1 0:0 x 1:3 2:2 0:1
   ```

   `x` means postponed.
10. Check:

| Where | What to look at |
|---|---|
| Leaderboard → Standings | Points: 3 for the exact score, 1 for the right outcome |
| Leaderboard → Achievements | For example First Steps and Bullseye, with dates |
| Gear icon on Leaderboard | Members; kick, make admin, leave, delete |
| Chat tab | Global chat, league chat, **New private chat** |

With one phone: send a private message as `ana`, log out, log in as `ben` and open the Chat
tab. The message was held on the league server and arrives then. Global and league chat only
show messages sent while you are connected.

Type `matches` again for the next round, once `results` has closed the current one.

## 8. Use real match data

1. Get a free key at <https://www.football-data.org/>.
2. Put it in `config/secrets.env`:

   ```properties
   FOOTBALL_API_KEY=your-key-here
   ```

3. Check what your key can read:

   ```sh
   scripts/check-api.sh
   ```

   On the free plan `EL` and `UECL` fail (Server 1 skips them); the others should say `OK`.
4. Publish results for any open mock match day (`results`), then quit Server 1 (`quit`) and
   start it again with `scripts/server1.sh`. It should say `matches from football-data,
   schedule on`.

The schedule, in Skopje time:

| Time | What happens |
|---|---|
| 08:00 | Today's matches are sent to the leagues |
| 01:00 next day | Results are fetched and scored |
| Every 30 minutes until 06:00 | Retry while some matches are unfinished |
| 06:00 | Whatever is still unsettled is voided |

Server 1 must be running (the PC awake) for this. Missed jobs are caught up when it starts. On
a day without matches the Predict tab stays empty or shows the last scored day.

To go back to mock data: `MATCH_SOURCE=mock scripts/server1.sh`.

## 9. Stop, restart, reset

| Task | Command |
|---|---|
| Stop Server 1 | type `quit` in its terminal |
| Stop Server 2 | `Ctrl+C` in its terminal. k3s league pods keep running |
| Stop k3s and the registry | `scripts/k8s-down.sh` (keeps data) |
| Stop the databases | `docker compose stop` |
| Start again | `scripts/start-db.sh`, then section 3 (run `scripts/k8s-up.sh` first for k3s) |
| After changing league server code (k3s) | `scripts/k8s-up.sh`, then restart Server 2 |
| **Delete all data** | `scripts/reset.sh` (asks first; removes accounts, leagues and the cluster) |

After a reset, clear the app's data on the phone (**Settings → Apps → MatchPredict → Storage →
Clear data**), so old logins and chat history do not get mixed up with new accounts.

## 10. Deploy on two VMs

For testing, follow [`VM_TEST_GUIDE.md`](VM_TEST_GUIDE.md): every step written out, with automatic
(DHCP) addresses. It has worked with a real phone on that phone's hotspot. For a permanent setup
with fixed addresses follow [`deploy/vm/README.md`](../deploy/vm/README.md): VM-A runs Server 1, VM-B runs Server 2,
k3s, the registry and the league pods. In short:

1. Create two VMs with fixed addresses that the phone can reach (in VirtualBox use a
   **Bridged Adapter**).
2. Copy the project to `/opt/matchpredict` on both, without local files:

   ```sh
   rsync -a --exclude data --exclude build --exclude .gradle --exclude local.properties \
         --exclude config/secrets.env ./ USER@VM_ADDRESS:/opt/matchpredict/
   ```

3. Create `config/secrets.env` on both with the **same** `SERVER_SECRET`.
4. Follow the VM-A steps, then the VM-B steps, then the firewall table.
5. On your PC, build the app for VM-B and install it:

   ```sh
   ./gradlew :client-android:installDebug -PserverHost=<VM-B address>
   ```

The servers build on the VMs without the Android SDK.

## 11. Troubleshooting

| Problem | What to do |
|---|---|
| `adb devices` shows `unauthorized` | Unlock the phone and accept the USB debugging prompt. If none appears, use *Revoke USB debugging authorizations* in Developer options and replug |
| `adb devices` shows `no permissions` | `sudo apt install android-sdk-platform-tools-common`, `sudo usermod -aG plugdev "$USER"`, log in again, replug |
| Nothing listed | Use a data cable, and set the phone's USB mode to *File transfer* |
| `more than one device/emulator` | `export ANDROID_SERIAL=<serial>` |
| Install fails with a signature mismatch | Uninstall the old app first: `adb uninstall com.matchpredict.app` (removes its chat history) |
| App says **Cannot reach the server** (USB) | Both servers running? Run `scripts/phone-usb.sh` again. Was the app built by that script? |
| Login works but the leaderboard cannot be reached | `PUBLIC_HOST` is wrong: `127.0.0.1` for USB, the PC's address for Wi-Fi. Restart Server 2 |
| **Cannot reach the server** after changing networks or methods | The app remembers the last server address, even when a new build is installed over it. Correct **Server address (testing)** on the login screen: `127.0.0.1` for USB, else the PC's or VM-B's address; empty it for the built-in one |
| Nothing connects over Wi-Fi | Try the phone's own hotspot (section 6). Otherwise check `BIND_ADDRESS=0.0.0.0`, the firewall, that the router does not isolate Wi-Fi clients, and that **nearby devices** is allowed for the app |
| Creating a league fails (processes) | Read `data/leagues/league-N/league.log` and Server 2's output |
| Creating a league fails (k3s) | `docker exec mpa-k3s kubectl get pods -n matchpredict` and `docker exec mpa-k3s kubectl logs -n matchpredict deploy/league-1` (use the league's number) |
| `Address already in use` | Another copy is still running: `ss -ltnp \| grep -E ':700[01]'` |
| Server 2 never says `Connected to Server 1` | Start Server 1. Both must use the same `SERVER_SECRET` |
| Database errors at start | `scripts/start-db.sh` |
| `matches` says a day is already open | Type `results` first |
