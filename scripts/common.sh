#!/usr/bin/env bash
set -euo pipefail
umask 077
ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
die() { printf '%s\n' "$*" >&2; exit 1; }
[[ -n "${SONY_TV_IP:-}" ]] || die "Set SONY_TV_IP to the TV IPv4 address (example: export SONY_TV_IP=192.0.2.10). Optional SONY_TV_PORT defaults to 5555. Run scripts/01_inspect_and_backup.sh first."
TARGET="${SONY_TV_IP}:${SONY_TV_PORT:-5555}"
python3 - "$TARGET" <<'PY' || die "Use a single IPv4 address and a port between 1 and 65535."
from ipaddress import IPv4Address
import sys
try:
    host, port = sys.argv[1].split(":")
    addr = IPv4Address(host)
    if str(addr) != host or addr.is_unspecified or addr.is_multicast or not (port.isascii() and port.isdecimal() and str(int(port)) == port and 1 <= int(port) <= 65535):
        raise ValueError()
except ValueError:
    sys.exit(1)
PY
APP=com.braviafamily.tv
HOME_APP=$APP/.MainActivity
SERVICE=$APP/.remote.RemoteShortcutAccessibilityService
STORE="$ROOT/backups/$TARGET"
BASELINE="$STORE/baseline"
timed_adb() {
    python3 -c '
import subprocess,sys
try:
    sys.exit(subprocess.run(["adb"]+sys.argv[2:],timeout=int(sys.argv[1])).returncode)
except subprocess.TimeoutExpired:
    print("adb timed out",file=sys.stderr)
    sys.exit(124)' "$@"
}
tv() { timed_adb 12 -s "$TARGET" shell "$@" | tr -d '\r'; }
connect_tv() {
    timed_adb 7 connect "$TARGET" >&2 || true
    timed_adb 5 devices -l | awk -v t="$TARGET" '$1==t' > "$1"
    awk -v t="$TARGET" '$1==t && $2=="device"{ok=1} END{exit !ok}' "$1" ||
        die "Not authorized or offline. Check $1, select 一律允许 on the TV and repeat inspection."
}
resolve_home() {
    tv cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -n 1
}

# An address can be reassigned. Pin a digest of the device ID as well as the
# reviewed model and build. Never store or echo the raw ID.
device_key() {
    secure_get android_id | python3 -c '
import hashlib,re,sys
value=sys.stdin.read().strip()
if re.fullmatch("[a-fA-F0-9]{8,32}",value) and int(value,16):
    print(hashlib.sha256(value.encode()).hexdigest())'
}
snapshot_path() {
    [[ "$1" =~ ^[0-9]{8}-[0-9]{6}-[a-zA-Z0-9]+$ ]] || die "Invalid journal name"
    [[ -d "$STORE/$1" && ! -L "$STORE/$1" ]] || die "Missing local snapshot"
    printf '%s\n' "$STORE/$1"
}
check_snapshot() {
    local dir="$1"
    [[ -f "$dir/complete" && -s "$dir/home" && -s "$dir/enabled" &&
        -s "$dir/ro.product.model" && -s "$dir/ro.build.fingerprint" &&
        -s "$dir/device_key" && "$(cat "$dir/target")" == "$TARGET" ]] ||
        die "Incomplete snapshot or different device. Run inspection again."
    [[ "$(cat "$dir/ro.product.manufacturer" | tr '[:upper:]' '[:lower:]')" == sony &&
        "$(cat "$dir/user")" == 0 ]] || die "Expected Sony TV with owner profile 0."
}
verify_sony() {
    local approved field
    [[ -s "$BASELINE" && ! -L "$BASELINE" ]] ||
        die "No reviewed baseline. Inspect, review, then run scripts/01_inspect_and_backup.sh --approve <snapshot-path>."
    approved=$(snapshot_path "$(cat "$BASELINE")")
    check_snapshot "$approved"
    EXPECTED=$(cat "$approved/ro.build.fingerprint")
    [[ "$(tv am get-current-user)" == 0 ]] || die "Expected owner profile"
    [[ "$(tv getprop ro.build.fingerprint)" == "$EXPECTED" &&
        "$(tv getprop ro.product.model)" == "$(cat "$approved/ro.product.model")" &&
        "$(device_key)" == "$(cat "$approved/device_key")" ]] || die "Device or firmware changed. Review the baseline before applying."
    check_snapshot "$1"
    for field in device_key ro.product.model ro.build.fingerprint; do
        cmp -s "$approved/$field" "$1/$field" || die "Snapshot does not match reviewed device."
    done
}
verify_component() {
    [[ "$1" =~ ^[A-Za-z0-9_.]+/[A-Za-z0-9_.]+$ ]] || die "Invalid component"
}
secure_get() { tv settings --user 0 get secure "$1"; }
secure_restore() {
    if [[ "$2" == null ]]; then
        tv settings --user 0 delete secure "$1"
    else
        [[ "$2" =~ ^[A-Za-z0-9_.:/]*$ ]] || die "Unexpected secure setting"
        if [[ -z "$2" ]]; then
            tv settings --user 0 put secure "$1" "''"
        else
            tv settings --user 0 put secure "$1" "$2"
        fi
    fi
    [[ "$(secure_get "$1")" == "$2" ]] || die "Could not restore $1"
}
# No package in the permitted inventory has been verified to serve only ads.
# A new entry requires evidence and a deliberate change to this exact-name list.
verified_optional() {
    case "$1" in
        com.sony.*|com.android.*|android*|com.google.*|*launcher*|*Launcher*|com.braviafamily.tv|*bluetooth*|*remote*|*settings*|*systemui*|*cec*|*tvinput*|*tvx*) return 1 ;;
        *) return 1 ;;
    esac
}
