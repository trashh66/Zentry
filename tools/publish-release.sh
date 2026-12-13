#!/bin/sh
# Prepares a built APK for release: tools/publish-release.sh app-release.apk versionCode versionName
set -e
apk="$1"; code="$2"; name="$3"
[ -f "$apk" ] && [ -n "$code" ] && [ -n "$name" ] || { echo "usage: $0 app-release.apk versionCode versionName" >&2; exit 1; }
cd "$(dirname "$0")/.."
case "$apk" in /*) ;; *) apk="$OLDPWD/$apk" ;; esac
mkdir -p release
rm -f release/Zentry.apk release/Zentry.apk.sha256
cp "$apk" release/Zentry.apk
sha=$(sha256sum "$apk" | awk '{print $1}')
echo "$sha  Zentry.apk" > release/Zentry.apk.sha256
cat > release/notes.md <<NOTES
Zentry $name

Install the APK on your phone, or use Settings > App > Check for update in Zentry.

versionCode: $code
NOTES
ls -l release
