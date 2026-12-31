#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "$0")/common.sh"
# No universal ad-only package list. Never accept package names from the CLI.
candidates=()
if (( $# == 0 )); then
    printf 'DRY RUN %s — %d verified optional packages. No ADB calls.\n' "$TARGET" "${#candidates[@]}"
    exit 0
fi
[[ $# == 1 && "$1" == --apply ]] || die "Usage: $0 [--apply]"
out=$("$ROOT/scripts/01_inspect_and_backup.sh")
verify_sony "$out"
: > "$out/disabled_by_script.txt"
printf 'Journal %s\n' "$out"
if (( ${#candidates[@]} == 0 )); then
    echo "No verified ad-only packages. Nothing changed."
    exit 0
fi
for pkg in "${candidates[@]}"; do
    verified_optional "$pkg" || die "Protected or unverified package"
    grep -Fxq "package:$pkg" "$out/enabled" || continue
    # Keep the prior Android enabled-state override for exact default vs enabled restore.
    state=$(tv dumpsys package "$pkg" | sed -n 's/.*User 0:.* enabled=\([0-9]*\).*/\1/p' | head -n 1)
    [[ "$state" == 0 || "$state" == 1 ]] || die "Unknown original enabled state"
    printf '%s\n' "$state" > "$out/state-$pkg"
    printf '%s\n' "$pkg" > "$out/pending"
    tv pm disable-user --user 0 "$pkg"
    tv pm list packages -d | grep -Fx "package:$pkg"
    printf '%s\n' "$pkg" >> "$out/disabled_by_script.txt"
    mv "$out/pending" "$out/last_verified"
done
