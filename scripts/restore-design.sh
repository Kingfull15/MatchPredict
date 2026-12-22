#!/usr/bin/env bash
# Puts a saved design back: scripts/restore-design.sh <name>   (a folder in design-backups/)
# The current res/ folder is first saved to design-backups/before-restore-<time>/.
set -e
cd "$(dirname "$0")/.."
name=${1:?usage: scripts/restore-design.sh <name>   (one of: $(ls design-backups | tr '\n' ' '))}
[[ -d design-backups/$name/res ]] || { echo "No such backup: design-backups/$name" >&2; exit 1; }
safe=design-backups/before-restore-$(date +%Y%m%d-%H%M%S)
mkdir -p "$safe" && cp -r client-android/src/main/res "$safe/res"
rm -rf client-android/src/main/res
cp -r "design-backups/$name/res" client-android/src/main/res
echo "Restored $name. The previous design is saved in $safe. Rebuild the app."
