#!/usr/bin/env bash
# Run on VM-B, for testing on DHCP: asks for the current addresses, writes config/server2.env
# and restarts what depends on them. Press Enter to accept the value in brackets.
set -euo pipefail
cd "$(dirname "$0")/.."
env_file=config/server2.env
[[ -f $env_file ]] || { echo "$env_file is missing (see docs/VM_TEST_GUIDE.md, step 6.2)" >&2; exit 1; }

current() { sed -n "s/^$1=//p" "$env_file"; }
ask() {
    local answer
    read -rp "$1 [$2]: " answer
    answer=${answer:-$2}
    [[ $answer =~ ^([0-9]{1,3}\.){3}[0-9]{1,3}$ ]] || { echo "Not an IP address: $answer" >&2; exit 1; }
    echo "$answer"
}

old=$(current PUBLIC_HOST)
detected=$(ip route get 1.1.1.1 | sed -n 's/.* src \([0-9.]*\).*/\1/p')
server1=$(ask "IP of VM-A (Server 1)" "$(current SERVER1_HOST)")
server2=$(ask "IP of VM-B (this machine)" "$detected")

sed -i -e "s/^SERVER1_HOST=.*/SERVER1_HOST=$server1/" \
       -e "s/^PUBLIC_HOST=.*/PUBLIC_HOST=$server2/" \
       -e "s/^LEAGUE_SERVER2_HOST=.*/LEAGUE_SERVER2_HOST=$server2/" "$env_file"

if [[ $server2 != "$old" ]]; then
    export KUBECONFIG=/etc/rancher/k3s/k3s.yaml
    sudo systemctl restart k3s
    until kubectl get nodes >/dev/null 2>&1; do sleep 2; done
    # Running pods still call the old address. Server 2 recreates them when it starts;
    # their databases are on separate volumes and are kept.
    kubectl delete deployment --all -n matchpredict
fi
sudo systemctl restart matchpredict-server2
echo "Done. Type $server2 into the app's server address field."
