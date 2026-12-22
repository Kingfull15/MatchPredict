# Testing the whole system on two Ubuntu VMs

Server 1 runs on **VM-A**. Server 2, the Kubernetes (k3s) cluster, the image registry and every
league server run on **VM-B**. The phone talks only to VM-B. This is the layout of
`deploy/vm/README.md`, written out step by step.

> **Status:** run on two VirtualBox VMs on 2026-12-21. The app works when the PC is
> connected to the test phone's own hotspot (SIM card needed); on another Wi-Fi hotspot the phone
> could not reach VM-B (see [`HANDOFF.md`](HANDOFF.md)). VM restarts, section 9.1
> and a full automatic day also work; kick, leave and transfer admin have not been tried on a phone.
> If something differs, the troubleshooting table at
> the end covers the likely causes. There is no TLS, so use a private network only.

```
 Phone (hotspot) ─7000, 30100-30119──►  VM-B  Server 2 + k3s + registry + league pods
                                         │
                                         └──7001──►  VM-A  Server 1  ──► football-data.org
```

| Name | Example address | What runs there |
|---|---|---|
| PC | `192.168.12.55` | your PC: builds the app, copies the project |
| VM-A | `192.168.12.61` | Server 1, its PostgreSQL |
| VM-B | `192.168.12.62` | Server 2, its PostgreSQL, k3s, registry, league pods |

Use your own addresses everywhere you see `<VM-A>` and `<VM-B>`. `<SUBNET>` is your network in
the form `192.168.12.0/24`: `ip route` on the PC lists it on the line that ends with your PC's
address.

This guide leaves the VMs on **DHCP** (automatic addresses), which is enough for testing. When an
address changes, follow section 9.1.

## 1. Create the VMs

### 1.1 Hypervisor and network (the part that decides if it works)

The phone must reach VM-B directly, so the VMs need **bridged networking**: each VM gets its
own address on the network, like another computer.

**Network that worked:** put a SIM card in the test phone, turn on its hotspot and connect the PC to
it. On a different Wi-Fi hotspot the phone could not reach VM-B although the PC could, so start with
this one.

- **VirtualBox (recommended, works over Wi-Fi):** VM Settings → Network → Adapter 1 →
  *Attached to: Bridged Adapter*, choose your PC's network card (the Wi-Fi card if the PC uses
  Wi-Fi). Set *Promiscuous Mode* to *Allow All*.
- **VMware:** network adapter *Bridged*.
- **KVM / virt-manager:** bridging works only over a **wired** network card. The default
  `virbr0` network is NAT and the phone cannot reach it. On Wi-Fi use VirtualBox, or see
  appendix A.
- The router must not block Wi-Fi clients from reaching wired or virtual machines (look for
  *AP isolation* or *client isolation* and turn it off).

### 1.2 Sizes and installer

| | VM-A | VM-B |
|---|---|---|
| Ubuntu | Server 24.04 LTS | Server 24.04 LTS |
| CPUs | 1 | 2 |
| RAM | 2 GB | 4 GB (each league pod uses about 150 MB) |
| Disk | 15 GB | 30 GB |

In the installer: tick **Install OpenSSH server**, create the user `matchpredict` (any
password), and do not pick any snaps. Name the hosts `mp-server1` and `mp-server2`.

### 1.3 Addresses

Keep the installer's default (DHCP). On each VM, note its address:

```sh
ip -4 addr            # the enp0s3 (or similar) line, not 127.0.0.1 or docker0
```

That is `<VM-A>` on the first VM and `<VM-B>` on the second. Check from the PC with
`ping <VM-A>` and `ping <VM-B>`.

If your router lets you reserve an address for each VM's MAC address, do it: then the addresses
never change and you can ignore section 9.1. A phone hotspot normally cannot do this, and it may
move to a different subnet when it is restarted.

## 2. Prepare both VMs (run on each, over SSH)

```sh
sudo apt update && sudo apt -y upgrade
sudo apt -y install openjdk-21-jdk-headless docker.io docker-compose-v2 rsync curl ufw tmux
sudo usermod -aG docker matchpredict
sudo mkdir -p /opt/matchpredict && sudo chown matchpredict: /opt/matchpredict
sudo timedatectl set-timezone Europe/Skopje
sudo reboot
```

After the reboot, reconnect as `matchpredict` and check:

```sh
java -version                 # openjdk 21
docker ps                     # works without sudo (empty list is fine)
docker compose version
```

Both VMs need internet access (Gradle downloads its libraries and Docker pulls images).

## 3. Copy the project from the PC

This copies the files as they are on the PC, committed or not. On the PC, in the project folder:

```sh
for vm in <VM-A> <VM-B>; do
  rsync -a --delete --exclude .git --exclude .idea --exclude data --exclude build \
        --exclude .gradle --exclude local.properties --exclude 'config/*.env' \
        --exclude design-backups ./ matchpredict@$vm:/opt/matchpredict/
done
```

Run it again after every code change, then rebuild (`installDist`) and restart the service.
`--exclude 'config/*.env'` matters: it keeps the secrets and the `server1.env` / `server2.env`
files you create on the VMs, which `--delete` would otherwise remove on the next copy.

## 4. Secrets

The two servers prove themselves to each other with the same `SERVER_SECRET`. Create the file
on VM-A, then copy the identical file to VM-B.

On **VM-A**:

```sh
cd /opt/matchpredict
cp config/secrets.env.example config/secrets.env
sed -i "s/^SERVER_SECRET=.*/SERVER_SECRET=$(openssl rand -hex 24)/" config/secrets.env
nano config/secrets.env          # paste your football-data.org key after FOOTBALL_API_KEY=
chmod 600 config/secrets.env
```

From the **PC** (or VM-A), copy it to VM-B:

```sh
scp matchpredict@<VM-A>:/opt/matchpredict/config/secrets.env /tmp/secrets.env
scp /tmp/secrets.env matchpredict@<VM-B>:/opt/matchpredict/config/secrets.env
rm /tmp/secrets.env
ssh matchpredict@<VM-B> chmod 600 /opt/matchpredict/config/secrets.env
```

Check that `SERVER_SECRET` is identical on both: `grep SERVER_SECRET config/secrets.env`.

## 5. VM-A: Server 1

```sh
cd /opt/matchpredict
cat > config/server1.env <<EOF
BIND_ADDRESS=0.0.0.0
EOF
chmod 600 config/server1.env

docker compose up -d --wait server1-db          # PostgreSQL, restarts with Docker
./gradlew --no-daemon :server1:installDist      # first run downloads Gradle, takes minutes
scripts/check-api.sh                            # each competition prints OK
```

`check-api.sh` also shows `EL: FAILED` and `UECL: FAILED` on the free plan: that is expected
(see `docs/SYSTEM_OVERVIEW.md`). `CL`, `PL`, `PD`, `BL1` and `SA` should say `OK`.

Install the service:

```sh
sudo cp deploy/vm/server1.service /etc/systemd/system/matchpredict-server1.service
sudo systemctl daemon-reload
sudo systemctl enable --now matchpredict-server1
systemctl status matchpredict-server1 --no-pager
ss -ltn | grep 7001                              # listening on port 7001
```

Firewall (VM-A accepts Server 1's port only from your own network, and SSH). The whole subnet is
allowed so that the rule still works when VM-B gets a new address:

```sh
sudo ufw allow OpenSSH
sudo ufw allow from <SUBNET> to any port 7001 proto tcp
sudo ufw enable
```

## 6. VM-B: registry, k3s and Server 2

Do the steps in this order.

### 6.1 Registry and k3s

```sh
cd /opt/matchpredict
docker run -d --name registry --restart unless-stopped -p 127.0.0.1:5065:5000 \
    -v registry-data:/var/lib/registry registry:2

# k3s must find the registry under the name Docker pushes to. Do this BEFORE installing k3s.
sudo mkdir -p /etc/rancher/k3s
printf 'mirrors:\n  "localhost:5065":\n    endpoint: ["http://127.0.0.1:5065"]\n' \
    | sudo tee /etc/rancher/k3s/registries.yaml

# The user must exist (it does) so Server 2 can read the cluster's key file.
curl -sfL https://get.k3s.io | sudo sh -s - --disable traefik --disable metrics-server \
    --write-kubeconfig-group matchpredict --write-kubeconfig-mode 640
```

Check (wait up to a minute for `Ready`):

```sh
export KUBECONFIG=/etc/rancher/k3s/k3s.yaml
kubectl get nodes                      # mp-server2   Ready
kubectl get pods -A                    # coredns and local-path-provisioner Running
```

### 6.2 Server 2 and the league base image

```sh
cd /opt/matchpredict
docker compose up -d --wait server2-db
./gradlew --no-daemon :server2:installDist :league-server:installDist

docker build -t localhost:5065/league-server-base:1.0 \
    -f deploy/league-base/Dockerfile league-server/build/install/league-server
docker push localhost:5065/league-server-base:1.0
curl -s http://127.0.0.1:5065/v2/_catalog       # {"repositories":["league-server-base"]}
```

```sh
cat > config/server2.env <<EOF
BIND_ADDRESS=0.0.0.0
SERVER1_HOST=<VM-A>
PUBLIC_HOST=<VM-B>
LAUNCHER=kubernetes
KUBECONFIG=/etc/rancher/k3s/k3s.yaml
REGISTRY=localhost:5065
LEAGUE_SERVER2_HOST=<VM-B>
FIRST_LEAGUE_PORT=30100
LAST_LEAGUE_PORT=30119
EOF
chmod 600 config/server2.env

sudo cp deploy/vm/server2.service /etc/systemd/system/matchpredict-server2.service
sudo systemctl daemon-reload
sudo systemctl enable --now matchpredict-server2
journalctl -u matchpredict-server2 -n 20 --no-pager
```

The log must say `Connected to Server 1` (if VM-A's firewall or secret is wrong it will not).
`PUBLIC_HOST` is the address the phone is told to use for league servers. `LEAGUE_SERVER2_HOST`
is the address the league pods use to call Server 2. Both are VM-B here. 30100-30119 allows
20 leagues, which is plenty for a test.

### 6.3 Firewall on VM-B

k3s routes league traffic between the VM and its pods, so the firewall must allow that too:

```sh
sudo ufw allow OpenSSH
sudo ufw allow 7000/tcp                          # the app, and the league pods
sudo ufw allow 30100:30119/tcp                   # league servers (NodePorts)
sudo ufw allow from 10.42.0.0/16 to any          # pod network
sudo ufw allow from 10.43.0.0/16 to any          # cluster services
sudo ufw default allow routed                    # NodePort traffic is forwarded to the pods
sudo ufw enable
```

The databases (5434) and the registry (5065) listen on `127.0.0.1` only, so they need no rule.

## 7. Build and install the app on the phone

On the PC, with the PC and the VMs on the **phone's hotspot** (section 1.1):

```sh
./gradlew :client-android:installDebug -PserverHost=<VM-B>      # phone on USB
# or without a cable:
./gradlew :client-android:assembleDebug -PserverHost=<VM-B>
# copy client-android/build/outputs/apk/debug/client-android-debug.apk to the phone
```

`-PserverHost` only sets the starting address. Debug builds show it in the **Server address
(testing)** field on the login screen, where you can change it without rebuilding. The app
remembers what is in the field, even after installing a new build. Empty the field to go back to
the built-in address.

Before opening the app, check from the PC that the phone's path works:
`nc -zv <VM-B> 7000`. Open the app, allow **nearby devices** if asked, and check the address in
the field.

## 8. Test the whole system

You do not have to wait for 08:00. Use mock matches, which Server 1 publishes when you type a
command, so stop the service and run Server 1 by hand in a terminal on VM-A:

```sh
sudo systemctl stop matchpredict-server1
cd /opt/matchpredict
tmux new -s s1
set -a; source config/server1.env; set +a
MATCH_SOURCE=mock KICKOFF_DELAY_MINUTES=5 scripts/server1.sh
```

Server 2 reconnects by itself within seconds (`Connected to Server 1`). Then:

| Step | Do | Expect |
|---|---|---|
| 1 | Phone: register two accounts (use two phones, or log out and in) | Accepted |
| 2 | Phone A: create a league with Premier League | About 1 to 2 minutes, then the league appears. On VM-B `kubectl get pods -n matchpredict` shows `league-1` Running |
| 3 | Phone B: join with the code, Phone A accepts | Both see the league |
| 4 | VM-A console: type `matches` | Matches appear on the phones |
| 5 | Both phones: enter predictions before kickoff | Saved |
| 6 | VM-A console: type `results` | Leaderboard updates, achievements are awarded |
| 7 | Chat tab: global, league and private messages | Arrive live; a private message sent while the other phone is offline arrives when it reconnects |
| 8 | Admin: kick, leave, transfer admin, delete league | Pod disappears after delete |

Real data instead of mock (the journal then shows harmless `Skipping EL` / `Skipping UECL` lines
for the competitions the free plan does not serve; the others are published normally): leave Server 1 to systemd (`sudo systemctl start
matchpredict-server1`). It publishes at 08:00 and results at 01:00 and 06:00 (Europe/Skopje).
Check `journalctl -u matchpredict-server1 -f` the next day.

### Survival tests

1. **Pod restart:** `kubectl delete pod -n matchpredict -l app=league-1` (or the pod name from
   `kubectl get pods -n matchpredict`). The league comes back with its standings.
2. **Reboot VM-B:** `sudo reboot`. After about 2 minutes the app works again and leagues keep their
   standings. Check `systemctl status matchpredict-server2 k3s docker`.
3. **Reboot VM-A:** the DB container and the service start by themselves (containers have
   `restart: unless-stopped`); Server 2 reconnects.
4. **Server 1 down:** stop it. Logins, chat and leaderboards still work; only new matches and
   results wait.

## 9. After changing the code

On the PC: rsync again (step 3). If the app changed, install it again (step 7). On VM-A:
`./gradlew --no-daemon :server1:installDist && sudo systemctl restart matchpredict-server1`.
On VM-B: `./gradlew --no-daemon :server2:installDist :league-server:installDist`, rebuild and
push the base image (step 6.2), then `sudo systemctl restart matchpredict-server2`. Existing
league pods pick up the new base image when Server 2 starts.

### 9.1 When an address changes

Check with `ip -4 addr` on both VMs at the start of each test session.

1. **VM-B:** run the script. It shows the old VM-A address and the detected VM-B address; press
   Enter to accept a value or type a new one.

   ```sh
   /opt/matchpredict/scripts/vm-set-ip.sh
   ```

   It updates `config/server2.env` and restarts Server 2. If VM-B's own address changed, it also
   restarts k3s and recreates the league pods (their data is kept), so give the leagues a few
   minutes.
2. **Phone:** log out (League tab), type VM-B's address in **Server address (testing)** and log in.
3. **VM-A:** nothing to do. Only if the **subnet** changed, add the firewall rule again:
   `sudo ufw allow from <SUBNET> to any port 7001 proto tcp`

The script works on the test VMs. If it ever fails, edit the three addresses in
`config/server2.env` by hand (step 6.2) and restart k3s and `matchpredict-server2`.

## 10. Troubleshooting

| Problem | Check |
|---|---|
| App: *Cannot reach the server* | From the PC `nc -zv <VM-B> 7000`. On VM-B `ss -ltn \| grep 7000`, `sudo ufw status`. PC on the phone's hotspot (section 1.1)? Is the app's **Server address** field `<VM-B>`? |
| Everything stopped working since the last session | An address probably changed: section 9.1 |
| Login works, league leaderboard unreachable | Phone can reach 7000 but not 30100-30119: ufw rule, or `PUBLIC_HOST` wrong in `config/server2.env` |
| Server 2 never says `Connected to Server 1` | `nc -zv <VM-A> 7001` from VM-B; VM-A ufw rule; same `SERVER_SECRET` on both; Server 1 running |
| Creating a league times out | `kubectl get pods -n matchpredict`; `kubectl describe pod <pod> -n matchpredict`. `ImagePullBackOff`: registry empty or `/etc/rancher/k3s/registries.yaml` missing (`sudo systemctl restart k3s`) |
| League pod `Running` but league never ready | Pod cannot call Server 2: `kubectl logs <pod> -n matchpredict`; ufw rules for `10.42.0.0/16`, `LEAGUE_SERVER2_HOST` |
| Everything fails and ufw is on | Run `sudo ufw disable` on VM-B for a minute to see whether the firewall is the cause, then fix the rule and enable again |
| Server 2 fails: permission denied on k3s.yaml | k3s was installed before the user or flags: `sudo chgrp matchpredict /etc/rancher/k3s/k3s.yaml && sudo chmod 640 /etc/rancher/k3s/k3s.yaml` |
| Server 2 fails: docker permission denied | `id matchpredict` must list `docker`; log out and in, `sudo systemctl restart matchpredict-server2` |
| Database errors after a reboot | `docker ps` shows the postgres container? If not: `docker compose up -d --wait server1-db` (or `server2-db`) |
| `Address already in use` on VM-A when testing by hand | The service is still running: `sudo systemctl stop matchpredict-server1` |
| Chat or push seems stuck after a VM restart | Close and reopen the app; it reconnects on start |

Useful logs: `journalctl -u matchpredict-server1 -f` (VM-A), `journalctl -u matchpredict-server2 -f`
and `kubectl logs -n matchpredict deploy/league-1` (VM-B).

## Appendix A: KVM/virt-manager on a Wi-Fi PC

A Wi-Fi card cannot be bridged. VirtualBox (section 1.1) is the simple answer. If you must use
the NAT network `virbr0`, the VMs get addresses like `192.168.122.x`, which the phone cannot
reach. Then give Server 2 the PC's address for the phone and VM-B's own address for the pods:
`PUBLIC_HOST=<PC address>`, `LEAGUE_SERVER2_HOST=<VM-B NAT address>`, build the app with
`-PserverHost=<PC address>`, and forward ports 7000 and 30100-30119 from the PC to VM-B
(libvirt's firewall blocks new connections into `virbr0`, so the forward needs a libvirt hook
script). This path is untested; prefer bridging.
