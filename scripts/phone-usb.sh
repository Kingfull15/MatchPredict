#!/usr/bin/env bash
# Builds the app for a phone on a USB cable and installs it. The phone reaches the servers on
# this PC through the cable, so nothing is opened to the network.
# Start Server 2 with PUBLIC_HOST=127.0.0.1. Run again after replugging or rebooting the phone.
# With several devices connected, set ANDROID_SERIAL (see 'adb devices').
set -e
cd "$(dirname "$0")/.."
ADB="${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools/adb"
"$ADB" get-state >/dev/null
# Server 2, then the league server ports: local processes and the local k3s.
for port in 7000 $(seq 32000 32099) $(seq 30100 30119); do
    "$ADB" reverse "tcp:$port" "tcp:$port" >/dev/null
done
./gradlew -q :client-android:installDebug -PserverHost=127.0.0.1
"$ADB" shell am start -n com.matchpredict.app/.ui.LoginActivity
