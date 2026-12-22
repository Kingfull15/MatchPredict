# Deploying on two VMs

Set up once on two VirtualBox VMs (2026-12-21): the app works when the PC is on
the test phone's own hotspot (see `docs/HANDOFF.md`). The same parts were tested with k3s and the
registry running in Docker on one PC (`scripts/k8s-up.sh`).

Both VMs need fixed IPs (for testing on DHCP see `docs/VM_TEST_GUIDE.md`), Ubuntu or similar, JDK 21, Docker with the compose plugin, a
`matchpredict` user in the `docker` group, and this repository in `/opt/matchpredict`
owned by that user. The servers build without the Android SDK.

On **both**, create `config/secrets.env` from `config/secrets.env.example`, with the **same**
`SERVER_SECRET` on both (`openssl rand -hex 24`), and `chmod 600` it.

## VM-A: Server 1

```sh
cd /opt/matchpredict
cp deploy/vm/server1.env.example config/server1.env     # edit the address
# put FOOTBALL_API_KEY in config/secrets.env
scripts/check-api.sh                                    # EL and UECL fail on the free plan; the rest should say OK
docker compose up -d --wait server1-db
./gradlew :server1:installDist
sudo cp deploy/vm/server1.service /etc/systemd/system/matchpredict-server1.service
sudo systemctl enable --now matchpredict-server1
```

## VM-B: k3s, registry and Server 2

```sh
cd /opt/matchpredict
docker run -d --name registry --restart unless-stopped -p 127.0.0.1:5065:5000 \
    -v registry-data:/var/lib/registry registry:2
sudo mkdir -p /etc/rancher/k3s
printf 'mirrors:\n  "localhost:5065":\n    endpoint: ["http://127.0.0.1:5065"]\n' \
    | sudo tee /etc/rancher/k3s/registries.yaml
curl -sfL https://get.k3s.io | sudo sh -s - --disable traefik \
    --write-kubeconfig-group matchpredict --write-kubeconfig-mode 640

docker compose up -d --wait server2-db
./gradlew :server2:installDist :league-server:installDist
docker build -t localhost:5065/league-server-base:1.0 \
    -f deploy/league-base/Dockerfile league-server/build/install/league-server
docker push localhost:5065/league-server-base:1.0

cp deploy/vm/server2.env.example config/server2.env     # edit the addresses
sudo cp deploy/vm/server2.service /etc/systemd/system/matchpredict-server2.service
sudo systemctl enable --now matchpredict-server2
```

After changing the league server: build and push the base image again, then restart Server 2.

## Firewall (ufw)

| VM | Allow |
|---|---|
| VM-A | TCP 7001 from VM-B only |
| VM-B | TCP 7000 from clients and from the pod network `10.42.0.0/16`; TCP 30000-32767 from clients |

The databases and the registry listen on localhost only. Change the development database
passwords in `docker-compose.yml` and set `DB_PASSWORD` to match before real use.

## App

```sh
./gradlew :client-android:installDebug -PserverHost=<VM-B IP>
```

Debug builds remember the address in **Server address (testing)** on the login screen; check it there
if the app cannot connect.

## Check after installing

Reboot each VM once (this worked on the test VMs): `systemctl status matchpredict-server*` should show the services running,
and existing leagues should keep their standings.
