# Bravia Family TV

[English](README.md) · [简体中文](README.zh-CN.md) · [Architecture](docs/ARCHITECTURE.md) · [Package audit](docs/PACKAGE_AUDIT_GUIDE.md)

A three-card Android TV launcher for families who want to watch TV, return to an opera, or pick up a series with a remote. The home screen shows up to three playable previews above the focused library and keeps TV input one click away. The TV streams files from Quark Cloud Drive. No NAS, Docker container, or companion server is required.

| Remote action | What happens |
| --- | --- |
| **看电视** · Red | Switches to the chosen HDMI input. Cold-boot switching is optional. HOME returns to the launcher. |
| **看潮剧** · Green | Opens the Chaoshan Opera library. Press Green again to resume the most recently watched title. |
| **夸克追剧** · Yellow | Browses movies and grouped episodes, including 4K and HDR labels, playback history and external subtitles. |
| Press Up to reach the gear (via previews if present), then hold OK for 3 seconds | Opens **设置** for Quark login, mobile pairing, diagnostics, Sony settings and the installed apps list. |

The dock uses raised white icons on blue, red and purple gradients. Folders without a video preview use a layered sky-blue folder icon. The dots below the dock indicate the remote shortcuts.

When a library is empty, its page shows the last sync status and a refresh button. Press Down from the dock to browse your synced library. The color shortcuts are configurable. Some remotes reserve these keys for the system.

## Find and resume a title

- Both libraries have six tabs. Start with **精选** for opera or **推荐** for cinema. **新入未看** lists all unwatched titles, newest first. A green badge marks additions from the last 14 days. **常看热门** includes pinned operas and titles with at least two plays of the same episode.
- Use **最近看过** for opera history or **继续观看** to resume a movie or series. **目录** opens folders and **搜索** matches titles, episodes and filenames. The detail page resumes your latest unfinished episode or suggests the next unwatched one after a completed episode.
- Press OK on the sort control beside **全部潮剧** or **全部片库** to cycle through unwatched first, newest, most played and Chinese title order. Each library remembers its own choice.
- On an opera card, hold OK to pin or unpin the title. Press Menu for details. Press OK to play a single video or open a collection.

After login and folder binding, opera and cinema refresh independently. The TV checks for updates when you enter a library, open the directory tab, move up a folder or return to the app. A short cooldown limits repeat checks. Use the refresh button at any time to update the current library. Settings and the mobile console can refresh both.

## Playback in v1.5.0

An opera queue follows the order you selected. After an episode or title ends, you have five seconds to play the next item immediately or cancel. Press Back once to stay on the finished item and again to leave the player. In cinema, a series stays within its episodes and a standalone movie stops at the end. Playing from a folder queues the visible videos in that folder.

Keep focus on a title for 350 ms to prepare it silently. The TV can use data before you press Play. Moving away cancels preparation. A click takes over the same player, including any request still in progress. A short start skips the loading indicator. Playback speed and quality controls work as before.

On devices with enough space, the app keeps up to 192 MiB of recently used progressive media in its private cache. A change of account, file version, rendition or format isolates the cached bytes. Signed links stay in memory for up to six minutes. If the drive explicitly rejects a large original, automatic playback remembers that response for up to a day in this process. Choose **原画直连** to check again without interrupting the current picture on refusal. Network speed, file layout and the available renditions still determine startup time and quality.

Hold OK on the gear for three seconds and open **本机诊断信息** to see media usage, the limit and free storage. Caching pauses for this session if less than 384 MiB is free at startup. Choose **清空媒体缓存** on the TV or in the paired phone console’s **诊断** tab to stop prewarming, remove cached media and forget temporary playback links and refusal results. The panel reports how much was freed. Your Quark login, folder bindings, viewing history and opera preferences stay intact. Focusing another title can fill the cache again.

Press Up or Down during playback to open the controls. Select **倍速** for 0.5×, 0.75×, 1×, 1.25×, 1.5× or 2×. A blue badge indicates a change from normal speed. The speed stays in effect across quality changes and episodes until you leave the player.

If the original is unavailable or unsupported, the player tries Quark cloud streams. **清晰度** lists the cloud renditions returned for the video after a successful lookup. The badge pairs the active rendition with a resolution class based on the video dimensions reported by Media3. A gold badge marks a 4K or 2K rendition or a 2160p or 1440p picture. Availability depends on the file and account.

When Quark is still preparing the video, the TV retries every three seconds up to eight times. Select **立即重试** to skip the delay or press Back to exit. If it still needs time, select **重试播放** later.

## Compatibility

| Platform | Evidence |
| --- | --- |
| Sony BRAVIA Android TV 12, 32-bit `armeabi-v7a` | Tested on hardware with HOME, HDMI passthrough, color keys, Quark streaming, MP4 and HLS playback, 1080p AVC, 4K Main 10 HEVC, stereo AAC, SRT and resume. |
| Android TV 9–14 (API 28–34) | Intended range. Other firmware and devices need separate checks. The deployment scripts require Sony firmware and owner profile 0. |

HDR, Dolby Vision and audio format support depend on the device, display, file and installed codecs. Filename badges describe the source. They do not confirm the active decoder mode.

## Build and verify

Install JDK 17, Android SDK Platform 34, Build Tools 34.0.0 and platform-tools. Set `ANDROID_HOME` to your SDK or set `sdk.dir` in an untracked `local.properties`. Use Bash and Python 3 for the deployment tools.

```sh
./gradlew test lint lintRelease assembleRelease
for script in scripts/*.sh; do bash -n "$script" || exit 1; done
python3 scripts/test_safety.py
```

The Gradle 8.7 wrapper builds `app/build/outputs/apk/release/app-release.apk` with R8 and resource shrinking. The offline script tests use a simulated ADB executable. Only debug builds contain the synthetic media test routes.

Personal release builds use the local debug signing key by default. Keep your key for future upgrades. For independent distribution, configure your own signing key **before the first install** with `-PcustomSigning=true` and local `signing.properties` containing `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. Keep both files private. A different certificate cannot update an installed app in place.

Use the same signing key and install the new APK over the existing app. Room v3 preserves watch history, pins, renames and hidden titles. It infers an initial play and completion count from existing progress. The phone console can still restore older version 1 backups.

## Set up a TV you own

Use a trusted network. Authorize the computer on the TV and keep the stock launcher enabled. The example address belongs to a documentation range. Replace it with your TV’s IPv4 address. The optional `SONY_TV_PORT` defaults to 5555.

```sh
export SONY_TV_IP=192.0.2.10
snapshot=$(scripts/01_inspect_and_backup.sh)
printf '%s\n' "$snapshot"
```

Inspect the snapshot locally. Check the model, firmware, current HOME, owner profile, enabled packages, HDMI inputs and accessibility state. After confirming the device, pin this specific snapshot and preview the setup.

```sh
scripts/01_inspect_and_backup.sh --approve "$snapshot"
scripts/02_install_and_setup.sh
```

For a **fresh install**, run `scripts/02_install_and_setup.sh --apply` only after reviewing the preview. It takes another backup, installs the release APK, appends the color-key accessibility service and requests HOME. It refuses to overwrite an existing install. Test HOME and Back, then select the physical HDMI input in the console if detection is ambiguous. Verify manual switching before enabling boot-to-HDMI. Keep a private copy of the complete `backups/` directory. Disable network debugging when you finish.

### Roll back

Reconnect the same TV, authorize ADB, and set the same target variables. Run the restore from the project root.

```sh
scripts/04_rollback_all.sh --apply
```

This restores the recorded HOME, accessibility settings and any package overrides journaled by the scripts. The app, login and watch history stay installed. Turn off optional boot switching in Settings before retiring the launcher. The scripts stop on device, firmware or conflicting settings changes. Keep the original journal for review. Rollback covers recorded changes only. The optional package script ships with an empty allowlist.

## Connect Quark and choose folders

1. Open **设置** and select **扫码登录夸克**. Scan the TV with the Quark app and confirm. The TV completes login even if your phone browser sleeps.
2. Scan the separate **手机管理台** QR with your phone camera. The console runs at `http://<tv-ip>:8765` while Settings is visible. Each opening creates a fresh pairing code.
3. In **目录**, select existing media folders or create new ones. Bind each to opera or cinema and sync. Sync walks subfolders, so choose dedicated media folders. The TV can refresh the library later.

## Privacy and service terms

The console uses plain HTTP on the local network. Anyone who can see the pairing code can use it during that session. The code expires when Settings closes. Never expose ADB or the console to the internet. Prefer QR login over pasting a cookie. Android Keystore protects the encryption key for stored credentials. Local catalog data, watch history, snapshots and exported settings can still be sensitive.

The app can query TMDB for your synced movies and series when configured. Artwork uses a separate HTTP client. Report issues with synthetic examples only. Remove addresses, QR codes, identifiers, account details, filenames, logs and signed links before sharing.

This independent project is unaffiliated with Sony, Apple, Quark and TMDB. Use authorized accounts and only content you own or have permission to play. The community integrations use web APIs that can change or stop working. Membership and provider terms apply. The project supplies no media, subscriptions or credentials.

[MIT License](LICENSE) · [Third-party notices](THIRD_PARTY_NOTICES.md)
