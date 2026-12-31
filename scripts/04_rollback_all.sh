#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "$0")/common.sh"
if (( $# == 0 )); then
    printf 'DRY RUN %s — restore journaled packages, previous HOME and accessibility, keep app data. No ADB calls.\n' "$TARGET"
    exit 0
fi
[[ "$1" == --apply && ( $# == 1 || ( $# == 2 && "$2" == --remove-app ) ) ]] || die "Usage: $0 [--apply [--remove-app]]"
snapshot=$("$ROOT/scripts/01_inspect_and_backup.sh")
verify_sony "$snapshot"
# Stop before any restore if an independent change needs review. Older local
# journals predate device_key, so require the original model and build as well.
if [[ -e "$STORE/active" ]]; then
    [[ -s "$STORE/active" && ! -L "$STORE/active" ]] || die "Invalid active journal"
    out=$(snapshot_path "$(cat "$STORE/active")")
    [[ "$(cat "$out/ro.build.fingerprint")" == "$EXPECTED" ]] || die "Wrong backup"
    cmp -s "$snapshot/ro.product.model" "$out/ro.product.model" || die "Wrong TV model"
    if [[ -e "$out/device_key" ]]; then
        cmp -s "$snapshot/device_key" "$out/device_key" || die "Wrong TV"
    fi
    old=$(cat "$out/home")
    verify_component "$old"
    if [[ -e "$out/home_attempted" ]]; then
        case "$(resolve_home)" in
            "$HOME_APP"|"$APP/$APP.MainActivity"|"$old") ;;
            *) die "HOME changed independently. Review $snapshot before continuing." ;;
        esac
    fi
    if [[ -e "$out/accessibility_attempted" ]]; then
        services=$(cat "$out/services")
        enabled=$(cat "$out/accessibility_enabled")
        now=$(secure_get enabled_accessibility_services)
        bit=$(secure_get accessibility_enabled)
        [[ "$services" =~ ^[A-Za-z0-9_.:/]*$ && "$enabled" =~ ^(0|1|null)$ &&
            ( "$now" == "$services" || "$now" == "$(cat "$out/expected_services")" ) &&
            ( "$bit" == 1 || "$bit" == "$enabled" ) ]] ||
            die "Accessibility changed independently. Review $snapshot before continuing."
    fi
fi
for log in "$STORE"/*/disabled_by_script.txt; do
    [[ -f "$log" && ! -e "$log.restored" ]] || continue
    dir=$(dirname "$log")
    cmp -s "$snapshot/device_key" "$dir/device_key" &&
        cmp -s "$snapshot/ro.build.fingerprint" "$dir/ro.build.fingerprint" || die "Package journal mismatch"
    { cat "$log"; if [[ -s "$dir/pending" ]]; then cat "$dir/pending"; fi; } | sort -u |
    while IFS= read -r pkg; do
        verified_optional "$pkg" || die "Unverified rollback entry"
        grep -Fxq "package:$pkg" "$dir/enabled" || die "Not originally enabled"
        case "$(cat "$dir/state-$pkg")" in
            0) tv pm default-state --user 0 "$pkg" ;;
            1) tv pm enable --user 0 "$pkg" ;;
            *) die "Missing enabled-state backup" ;;
        esac
        tv pm list packages -e | grep -Fx "package:$pkg"
    done
    touch "$log.restored"
done
[[ -s "$STORE/active" ]] || { echo "No active setup journal"; exit 0; }
[[ -n "${out:-}" ]] || die "Journal changed while restoring"
if [[ -e "$out/home_attempted" ]]; then
    case "$(resolve_home)" in
        "$HOME_APP"|"$APP/$APP.MainActivity") tv cmd package set-home-activity --user 0 "$old" ;;
        "$old") ;;
        *) die "HOME changed independently. Review $snapshot before continuing." ;;
    esac
    [[ "$(resolve_home)" == "$old" ]] || die "Original HOME not restored"
fi
if [[ -e "$out/accessibility_attempted" ]]; then
    services=$(cat "$out/services")
    now=$(secure_get enabled_accessibility_services)
    [[ "$now" == "$services" || "$now" == "$(cat "$out/expected_services")" ]] ||
        die "Accessibility changed independently. Review $snapshot before continuing."
    secure_restore enabled_accessibility_services "$services"
    secure_restore accessibility_enabled "$(cat "$out/accessibility_enabled")"
fi
if [[ "${2:-}" == --remove-app && -e "$out/installed" ]]; then
    [[ "$(resolve_home)" == "$old" ]] || die "Original HOME must be active before removal"
    timed_adb 60 -s "$TARGET" uninstall "$APP"
fi
mv "$STORE/active" "$out/rolled_back"
printf 'Restored recorded state. Pre-rollback snapshot %s\n' "$snapshot"
