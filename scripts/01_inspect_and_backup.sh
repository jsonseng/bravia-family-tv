#!/usr/bin/env bash
# Read-only inspection. Do not add deployment operations here.
set -euo pipefail
source "$(dirname "$0")/common.sh"
if (( $# > 0 )); then
    [[ $# == 2 && "$1" == --approve ]] || die "Usage: $0 [--approve <reviewed-snapshot-path>]"
    dir=$(snapshot_path "$(basename "$2")")
    [[ "$2" == "$dir" ]] || die "Use the complete snapshot path printed by this script."
    check_snapshot "$dir"
    ( set -C; basename "$dir" > "$BASELINE" ) || die "A baseline already exists. Never overwrite an active setup."
    echo "Pinned reviewed snapshot for $TARGET. No TV changes."
    exit 0
fi
mkdir -p "$STORE"
OUT=$(mktemp -d "$STORE/$(date +%Y%m%d-%H%M%S)-XXXXXX")
printf '%s\n' "$OUT"
connect_tv "$OUT/devices.txt"
printf '%s\n' "$TARGET" > "$OUT/target"
tv am get-current-user > "$OUT/user"
device_key > "$OUT/device_key"
for key in ro.product.manufacturer ro.product.model ro.product.cpu.abi ro.product.cpu.abilist ro.build.fingerprint ro.build.version.release ro.build.version.sdk; do
    tv getprop "$key" > "$OUT/$key"
done
tv wm size > "$OUT/size"
tv wm density > "$OUT/density"
tv df -h /data > "$OUT/storage"
resolve_home > "$OUT/home"
tv pm list packages -e > "$OUT/enabled"
tv pm list packages -d > "$OUT/disabled"
tv dumpsys tv_input > "$OUT/tv_input"
tv dumpsys accessibility > "$OUT/accessibility"
timed_adb 5 -s "$TARGET" shell dumpsys media.codec > "$OUT/codecs" || echo "Codec snapshot unavailable" >&2
touch "$OUT/complete"
