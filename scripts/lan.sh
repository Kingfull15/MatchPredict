#!/usr/bin/env bash
# Runs the system over the real network, addressed by IP like a deployment, to test with a phone.
#   scripts/lan.sh server1    Server 1 listening on the LAN address (add MATCH_SOURCE=mock for the typed demo)
#   scripts/lan.sh server2    Server 2, reaching Server 1 by that address; league servers as local processes
#   scripts/lan.sh app        builds the app with that address and installs it (USB), else leaves the APK
# LAN_IP overrides the detected address. Start the databases first: scripts/start-db.sh
set -e
cd "$(dirname "$0")/.."
LAN_IP=${LAN_IP:-$(ip route get 1.1.1.1 | sed -n 's/.* src \([0-9.]*\).*/\1/p')}
[[ -n $LAN_IP ]] || { echo "Cannot find the LAN address; set LAN_IP" >&2; exit 1; }
echo "Using $LAN_IP"
case ${1:-} in
    server1)
        BIND_ADDRESS=$LAN_IP exec scripts/server1.sh ;;
    server2)
        BIND_ADDRESS=0.0.0.0 PUBLIC_HOST=$LAN_IP SERVER1_HOST=$LAN_IP exec scripts/server2.sh ;;
    app)
        if ~/Android/Sdk/platform-tools/adb devices 2>/dev/null | grep -qw device; then
            ./gradlew :client-android:installDebug -PserverHost="$LAN_IP"
        else
            ./gradlew :client-android:assembleDebug -PserverHost="$LAN_IP"
            echo "No phone on USB. Copy client-android/build/outputs/apk/debug/client-android-debug.apk to the phone."
        fi ;;
    *) echo "usage: scripts/lan.sh server1|server2|app" >&2; exit 1 ;;
esac
