#!/usr/bin/env bash
# Builds the Android app and installs it on the running emulator or connected phone.
set -e
cd "$(dirname "$0")/.."
./gradlew -q :client-android:installDebug
"${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools/adb" shell am start -n com.matchpredict.app/.ui.LoginActivity
