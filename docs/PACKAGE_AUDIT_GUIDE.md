# Auditing pre-installed TV packages

[English guide](../README.md) · [中文指南](../README.zh-CN.md) · [Recovery design](ARCHITECTURE.md)

A package name is weak evidence of what an app does. A store, recommendations screen or partner shortcut can also support provisioning, input selection or updates. Start with a read-only inventory and keep the original launcher usable.

## Collect evidence privately

Set the target as in the [setup guide](../README.md#set-up-a-tv-you-own). Run `scripts/01_inspect_and_backup.sh` and keep the absolute path it prints. The `enabled`, `disabled`, `home`, `accessibility` and `tv_input` files are local evidence. No baseline approval is needed to inspect.

For an application you recognize, use read-only queries. Replace the fictional package below with a name from your own inventory.

```sh
target="${SONY_TV_IP:?Set the TV address}:${SONY_TV_PORT:-5555}"
adb -s "$target" shell pm list packages -f -i
adb -s "$target" shell dumpsys package org.example.tv.demo
```

Record the visible app label, installer and system path, the user-0 enabled state, services, receivers and permissions. Check the product documentation and test normal operations before considering any change. A system path or installer alone cannot establish that a package is optional.

| Category | Typical responsibilities | Default decision |
| --- | --- | --- |
| Protected | Android framework, System UI, Settings, permission controller, provisioning, updates, media codecs, DRM, TV input, HDMI-CEC, power, audio, Bluetooth, remotes and accessibility | Leave enabled. |
| Recovery and daily use | Stock HOME, other launchers, casting, cloud libraries, video apps and account services | Keep enabled, especially the original HOME. |
| Unverified optional | Promotions, stores and partner shortcuts | Retain until the exact firmware and dependencies have been reviewed. |

## Preserve a route back

The shipped `03_safe_debloat.sh` has zero approved package names and rejects arbitrary input. A dry run makes no ADB calls. Even with `--apply`, the unmodified script takes a backup and leaves packages unchanged.

For a local review, document each proposed change, owner approval, expected impact, original enabled override and restoration method. A default state and a force-enabled state are distinct. If a separately reviewed build ever journals package changes, retain the matching scripts, baseline and all journals together. Verify HOME, inputs, CEC, power, remote keys, audio, casting and Settings after each change. Stop on any unexpected result.

Share only synthetic examples. Raw dumps can reveal installed apps, device identifiers, viewing habits and network details.
