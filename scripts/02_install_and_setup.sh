#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "$0")/common.sh"
APK="$ROOT/app/build/outputs/apk/release/app-release.apk"
if (( $# == 0 )); then
    printf 'DRY RUN %s — snapshot, fresh install %s, append %s, request HOME %s. No ADB calls.\n' "$TARGET" "$APK" "$SERVICE" "$HOME_APP"
    exit 0
fi
[[ $# == 1 && "$1" == --apply ]] || die "Usage: $0 [--apply]"
[[ -s "$APK" ]] || die "Build assembleRelease first"
[[ ! -e "$STORE/active" ]] || die "An installation journal exists. Review or roll back first."
out=$("$ROOT/scripts/01_inspect_and_backup.sh")
verify_sony "$out"
old=$(cat "$out/home")
verify_component "$old"
[[ "$old" != "$APP/"* && "$old" != android/* ]] || die "Select a restorable original HOME first"
if grep -Fxq "package:$APP" "$out/enabled" "$out/disabled"; then
    die "Existing application found. Refusing to overwrite its binary or data."
fi
services=$(secure_get enabled_accessibility_services)
enabled=$(secure_get accessibility_enabled)
[[ "$services" =~ ^[A-Za-z0-9_.:/]*$ && "$enabled" =~ ^(0|1|null)$ ]] || die "Unexpected accessibility state"
[[ "$services" != *"$APP/"* ]] || die "Unexpected prior service registration"
printf '%s\n' "$services" > "$out/services"
printf '%s\n' "$enabled" > "$out/accessibility_enabled"
merged=$SERVICE
if [[ -n "$services" && "$services" != null ]]; then merged="${services%:}:$SERVICE"; fi
printf '%s\n' "$merged" > "$out/expected_services"
( set -C; basename "$out" > "$STORE/active" ) || die "Another install is active"
trap 'echo "Review journal before retry or rollback: $out" >&2' ERR
timed_adb 120 -s "$TARGET" install --user 0 "$APK"
tv pm path "$APP" | grep '^package:'
touch "$out/installed"
touch "$out/accessibility_attempted"
tv settings --user 0 put secure enabled_accessibility_services "$merged"
tv settings --user 0 put secure accessibility_enabled 1
[[ "$(secure_get enabled_accessibility_services)" == "$merged" && "$(secure_get accessibility_enabled)" == 1 ]]
touch "$out/home_attempted"
tv cmd package set-home-activity --user 0 "$HOME_APP"
case "$(resolve_home)" in "$HOME_APP"|"$APP/$APP.MainActivity") ;; *) die "Sony did not accept HOME. Roll back using $out" ;; esac
printf 'HOME and secure settings verified. Check actual shortcut delivery on TV. Journal %s\n' "$out"
