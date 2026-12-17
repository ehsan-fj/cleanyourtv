# Sony KD-49X8000D CleanYourTV Setup & Maintenance Guide

This document summarizes the changes made to your **Sony KD-49X8000D** (`BRAVIA 4K GB`, Android TV 9 / API 28), and provides instructions for maintenance, customization, and full restoration.

---

## 1. Safety & USB Debugging Reminder

> [!WARNING]
> **Switch Off USB Debugging When Done:**
> Some Sony Android TV models cut or throttle power to the physical USB ports while USB debugging is active, which can cause connected USB flash drives, hard drives, or TV tuners to disconnect or misbehave. Additionally, leaving ADB open over Wi-Fi exposes a debugging interface on your local network.
>
> Once you are happy with the setup, turn off USB debugging on the TV:
> **Settings → Device Preferences → Developer options → USB debugging → OFF**
>
> *(The custom launcher, debloated state, and all changes will continue running normally without USB debugging!)*

---

## 2. Fast Restoration

If you ever want to revert back to the stock Sony Android TV launcher and re-enable all original system apps, run the provided restore script:

```bash
TV_HOST=192.168.1.40 backup/restore_backup.sh
```

### What `restore_backup.sh` does:
1. Re-enables all 25 debloated packages tracked in `backup/debloated_packages.txt`.
2. Re-enables the stock Sony Android TV launcher (`com.google.android.tvlauncher`).
3. Resets the default Home activity back to `com.google.android.tvlauncher/.MainActivity`.
4. Restores system animation scales to 1.0x.
5. Launches the stock home screen on the TV.

---

## 3. How to Re-Enable Any Individual App

If you want to bring back a specific app or service (such as Netflix, Apple TV, Spotify, or Samba TV):

### Method A: Over ADB / Python Tool
From your computer terminal in this repo:
```bash
# Example: Re-enable Netflix
TV_HOST=192.168.1.40 tools/venv/bin/python -I tools/tv.py 'pm enable com.netflix.ninja'

# Example: Re-enable Apple TV
TV_HOST=192.168.1.40 tools/venv/bin/python -I tools/tv.py 'pm enable com.apple.atve.androidtv.appletv'

# Example: Re-enable Spotify
TV_HOST=192.168.1.40 tools/venv/bin/python -I tools/tv.py 'pm enable com.spotify.tv.android'
```

### Method B: Directly on the TV (No Computer Needed)
1. Go to **Settings → Apps → See all apps**.
2. Scroll to the bottom to **Disabled apps**.
3. Select the app you wish to re-enable and click **Enable**.

---

## 4. Rebuilding & Installing the Launcher

The native launcher source code is located in `launcher/`. If you modify `config.xml`, this TV's
`device/sony-kd49x8000d/config.json`, or source files, re-build and re-install with:

```bash
TV_HOST=192.168.1.40 INPUT_KEY_SERVICE=1 launcher/build-and-install.sh
```

### This TV's build: English only, which leaves room for a feature

The APK is size-gated (480 KB), and this TV's UI is English, so its build drops the 23 other
translations:

```bash
cd launcher
JAVA_HOME=... ANDROID_HOME=... ./gradlew --no-daemon -PresourceLocales=en assembleRelease
```

That takes the APK from about 491 KB to about 342 KB — roughly 149 KB of headroom for a later
feature. Without the property the build keeps every locale, exactly as upstream and CI build it.
The photo engine also decodes at the display's own 1920×1080 rather than 4K (2026-10-25), which
took idle PSS from 46–67 MB down to 25–31 MB; see `work/features-plan.md`.

---

## 5. Audio Output: Sound Bar, TV Speakers and Headphones

Your Sony TV previously defaulted to TV speakers when powering on because the LG sound bar on HDMI 3/ARC was still waking up when the TV initially sent its CEC query.

Three routes sit side by side: Sony's CEC choice between the bar and the TV's own speakers, and Android's
independent A2DP route for Bluetooth headphones. The launcher drives both.

- **How it works:** Communicates directly with Sony's internal `com.sony.dtv.braviasyncservice.BraviaSyncService` via IPC (`MSG_CHANGE_PEER_AUDIO_MODE`), sending mode `1` (Audio System) after a 3.5s and 7s delay once the sound bar is fully awake.
- **Bluetooth-aware:** If A2DP headphones are connected, the launcher sends mode `0` (**TV speakers**) instead, so the sound bar stays silent while the headphones play. With **Auto** it goes back to the sound bar when they disconnect. See [section 13](#13-bluetooth-headphones-re-pairing--reconnecting).
- **Triggers:**
  1. **Standby Wake:** `ForkHome` listens to `ACTION_SCREEN_ON` while Home's activity is alive, so it
     still fires when another app is in front.
  2. **Cold Boot:** Listens to `BOOT_COMPLETED` via `AudioSyncReceiver`.
  3. **Launcher Resume:** `ForkHome.afterResume()` runs at the end of `MainActivity.onResume()`.
  4. **Headphones:** `BluetoothAudioControl` switches the route on A2DP connect/disconnect.
- **Manual choice:** **Launcher settings → Audio output** offers `Auto`, `Sound bar`, `TV speakers` and
  `Headphones`, with a `Now: …` line showing what the TV is really doing.
  - `Auto` is the behaviour above: the sound bar, and TV speakers while headphones are connected.
  - `Sound bar` and `TV speakers` force that route at boot, screen-on and Home resume. The automatic
    paths leave a manual choice alone, so it survives a restart until you pick `Auto` again.
  - `Headphones` puts Sony on the TV speakers and asks the paired A2DP headset to connect
    (`PLT BB PRO 2` here). If no audio device is paired it says so instead of failing quietly.
  - The choice is stored as `audio_route` in the launcher's own `launcher_settings` preferences, so
    clearing that app's data is the way back to `Auto`.
- **Reading the route:** `settings get global hdmi_system_audio_control_enabled` — `1` = sound bar,
  `0` = TV speakers. The `Now:` line reads this flag plus `AudioManager`'s A2DP state. Checked on this
  TV on 2026-10-26: every choice moved the flag, the bar and the TV speakers were confirmed by ear, and
  a saved `TV speakers` survived a launcher restart where the old build forced the bar back.
- **Manual Trigger over ADB (for testing):**
  ```bash
  # Connect to LG Sound Bar (do not use while Bluetooth headphones are connected):
  TV_HOST=192.168.1.40 tools/venv/bin/python -I tools/tv.py 'am broadcast -n com.gathin.tvhome/.AudioSyncReceiver -a com.gathin.tvhome.ACTION_SYNC_AUDIO --ei mode 1'

  # Switch to TV Speakers:
  TV_HOST=192.168.1.40 tools/venv/bin/python -I tools/tv.py 'am broadcast -n com.gathin.tvhome/.AudioSyncReceiver -a com.gathin.tvhome.ACTION_SYNC_AUDIO --ei mode 0'
  ```

> [!NOTE]
> The manual broadcasts are explicit test triggers: they bypass both the A2DP guard and
> the saved route, and do not change the Launcher settings choice. With headphones
> connected, use mode `0`; mode `1` forces the sound bar and may play audio in both
> places.

---

## 6. Changing the Dock Order or Wallpaper

You can change the dock apps, grid columns, or set a custom wallpaper **without rebuilding the launcher** by pushing a theme configuration, or by changing this TV's own `device.json`.

### Method A: Live Theme (No Rebuild Required)
Create a folder (e.g. `themes/mytheme/`) containing a `config.json`:

```json
{
  "dock_apps": [
    "com.google.android.youtube.tv",
    "org.jellyfin.androidtv",
    "com.vewd.core.integration.dia",
    "nz.co.tvnz.ondemand.tv"
  ],
  "columns": 4,
  "background_color": "#000000",
  "wallpaper": true
}
```

If using a custom wallpaper, drop a `wallpaper.jpg` (recommended 1920×1080 dark JPEG, under 300 KB) into `themes/mytheme/`.

Then apply it over ADB:
```bash
TV_HOST=192.168.1.40 tools/theme.sh themes/mytheme
```

To remove the theme overlay and revert to `device.json` and the built-in defaults:
```bash
TV_HOST=192.168.1.40 tools/theme.sh --reset
```

### Method B: This TV's `device.json` (Recommended)
[`device/sony-kd49x8000d/config.json`](device/sony-kd49x8000d/config.json) is pushed as
`device.json` and holds this TV's dock, hidden apps and Live TV package, as well as the fork's photo
and weather settings. Edit it and push:

```bash
TV_HOST=192.168.1.40 tools/push_device_config.sh
```

`config.xml` in the launcher source stays at upstream's defaults. A pushed theme's `config.json`
wins over `device.json` on any key both set, so a theme push can still override the dock.

### This TV's own settings: `device.json`
Both upstream's settings (`dock_apps`, `hidden_apps`, `live_tv_package`, `columns`, `background_color`
and the rest of the [`themes/README.md`](themes/README.md) keys) and the fork's own ones
(`dock_hide_seconds`, `photo_frame_idle`, `photo_frame_clock`, `wallpaper_shuffle_seconds`,
`show_weather`, `weather_city`) live in
[`device/sony-kd49x8000d/config.json`](device/sony-kd49x8000d/config.json), pushed to the TV as
`device.json` in the launcher's files folder. `Config` reads it over `config.xml` and under a pushed
theme's `config.json`; `ForkConfig` reads its six keys from the same file. The remote buttons are
mapped there too: `scan:583` (Netflix) opens Jellyfin, `scan:587` (Google Play) opens YouTube, and
the red, green, yellow and blue buttons pick Auto (`audio:auto`), the sound bar (`audio:bar`), TV
speakers (`audio:tv`) and Bluetooth headphones (`audio:phones`), and `scan:388` (the text/teletext
button) opens Launcher settings (`settings:launcher`):

```bash
TV_HOST=192.168.1.40 tools/push_device_config.sh
```

### Keeping the tile order: `setup-order.txt`
The one piece of setup only the launcher holds is the owner's own tile order (`order.txt` in the app's
private files); `device.json` on the host already carries the dock, the hidden apps and everything else.
A reinstall wipes the private files, and that is how an earlier one lost the custom order, so the
launcher keeps a plain copy beside its other files:

```text
/sdcard/Android/data/com.gathin.tvhome/files/setup-order.txt
```

It is rewritten on every launch and every reorder, in `order.txt`'s own format, with no permission and
no new state. Pull it into the repo before uninstalling or flashing:

```bash
TV_HOST=192.168.1.40 tools/venv/bin/python -I tools/tv.py \
  'cat /sdcard/Android/data/com.gathin.tvhome/files/setup-order.txt' > backup/setup-order.txt
```

After a reinstall, push that file back to the same path and start the launcher once: it puts the order
in place before reading it, and Home comes back in the owner's order. (`backup/` is gitignored.)

---

## 7. Dynamic Wallpaper Shuffle (Family Photos & Screen Saver)

The launcher includes an ultra-efficient, native wallpaper shuffle system designed specifically for the low-RAM hardware of the Sony Bravia:

### How it works:
- **Wake / Home Shuffle (Option A):** Whenever the TV turns on or you return to the home screen from an app or HDMI input, a new random wallpaper from the collection is displayed without repeating the last image.
- **Idle Shuffle (Option C):** When left idle on the home screen, the wallpaper automatically crossfades every **15 seconds** (configurable via `wallpaper_shuffle_seconds`).
- **Interactive Reset:** Pressing any button on the remote (D-pad, OK, etc.) immediately resets the 15-second countdown, ensuring photo transitions never interrupt browsing.
- **Pure Color Fidelity (Zero Tint):** The ambient accent glow from focused apps (e.g. YouTube red) is automatically disabled when wallpapers are active so photos appear with 100% natural, true colors.
- **Translucent Glass Dock & Lowered Profile:** The dock background is a subtle 27% translucent glass band with a frosted border instead of solid black, letting the bottom of the photo show through while browsing. The dock is also positioned closer to the bottom edge.
- **1-Minute Idle Auto-Hide (Configurable):** If the TV is left idle for **1 minute** (60 seconds, configurable), the dock, focused highlight, and app title smoothly fade out completely, giving you a full, unobstructed digital picture frame. Pressing any button on the remote instantly wakes up the UI without triggering accidental app launches.
- **The Full Photo Frame (`photo_frame_idle`):** With this on, the idle hide goes all the way: the greeting, clock, date, weather pill and the Inputs/Ethernet/Settings buttons fade out with the dock, the 25% scrim lifts off the photo, and only the picture and its EXIF date are left. Any key except the three below brings the whole Home screen back, and the key that wakes it is not passed on, so it never moves focus or opens an app.
  - **Remote, while the frame is up:** **Left** and **Right** step back and forward one photo. **OK** (or play/pause) stops and restarts the slideshow; the caption shows `Paused · OK to play` or `Playing` for a second and a half. Volume keys keep working and leave the frame alone.
  - **`"photo_frame_idle": true`** in `device.json` or a theme's `config.json`; default off, so a TV without the key behaves as before.
  - **`"photo_frame_clock": true`** keeps just the time and its AM/PM on screen, with the greeting and date gone. `false` (the default) leaves the photo completely clean. Try it: this TV runs with the clock kept.
  - A paused slideshow stays paused until OK is pressed again, and the walk back through photos remembers the last 30.
- **Configuring Auto-Hide Delay:**
  - **Quick CLI Tool:**
    ```bash
    TV_HOST=192.168.1.40 tools/set_dock_hide.sh 60    # 1 minute (default)
    TV_HOST=192.168.1.40 tools/set_dock_hide.sh 2m    # 2 minutes
    TV_HOST=192.168.1.40 tools/set_dock_hide.sh 0     # Disable auto-hide (always visible)
    TV_HOST=192.168.1.40 tools/set_dock_hide.sh --get # View current setting
    ```
    The script writes the TV's `device.json`, so a later theme push leaves the value alone; a later
    `tools/push_device_config.sh` replaces it with the repo file, so put a value you want to keep there too.
  - **In `device.json` (this TV):** `"dock_hide_seconds": 60`, or `"dock_hide_minutes": 1`; `0` disables it.
    Edit [`device/sony-kd49x8000d/config.json`](device/sony-kd49x8000d/config.json) and run
    `TV_HOST=192.168.1.40 tools/push_device_config.sh`.
  - **In a theme's `config.json`:** the same keys, which override `device.json` until the next theme push.
  - **Built-in default:** 60 seconds, set in `ForkConfig`, so a TV with no `device.json` still autohides.
- **Configuring Shuffle Interval:**
  - **In `device.json`:** `"wallpaper_shuffle_seconds": 15`, or in a theme's `config.json`.
  - **Built-in default:** 15 seconds.
- **Apple TV-Style Contrast Scrim:** A calibrated 25% dark scrim layer is placed over wallpapers so white text (clock, date) and frosted glass pill buttons remain crisp, readable, and high-contrast regardless of photo brightness. In the full photo frame the scrim fades off, so the picture shows at its true brightness; the caption keeps a text shadow so it stays readable on a bright photo.
- **Subtle Photo Caption (EXIF Date & Location):** When the dock auto-hides into digital photo frame mode, an unobtrusive caption (e.g. `24 December 2023`) automatically fades into the bottom-right corner. It extracts original photo capture dates directly from EXIF metadata (`DateTimeOriginal` / `DateTime`) and formats them cleanly. Pressing any remote button fades the caption out and brings the dock back.
- **Resource Efficiency & Zero Background Draw:**
  - Decodes images asynchronously on a single background worker thread using `RGB_565` format (~4 MB RAM footprint at rest, ~8 MB peak during crossfade).
  - Explicitly recycles previous bitmaps to avoid Android GC stutter.
  - Pauses all timers and threads completely (`onPause()`) when you open an app (YouTube, Jellyfin, Netflix) or switch to HDMI inputs — **0% CPU and 0 MB processing overhead while watching content**.
  - Handles photo rotation tags automatically via runtime EXIF transposition.

### Pushing or Updating Photos:

Use the bundled `tools/push_wallpapers.sh` script to optimize (auto-orient, Lanczos downscale to 4K [3840×2160], compress while preserving EXIF timestamps) and transfer photos in seconds. The TV keeps these as the master copies; the launcher decodes each one down to 1920×1080 at display time, so a 4K file costs storage only, not RAM:

```bash
# Push default family_photo/ directory:
TV_HOST=192.168.1.40 tools/push_wallpapers.sh

# Push from any custom directory:
TV_HOST=192.168.1.40 tools/push_wallpapers.sh /path/to/my/photos

# Replace existing photos completely (--clean flag):
TV_HOST=192.168.1.40 tools/push_wallpapers.sh /path/to/my/photos --clean
```

**Device Storage Locations:**
- Primary: `/sdcard/Android/data/com.gathin.tvhome/files/wallpapers/`
- Secondary / External: `/sdcard/Pictures/wallpapers/`

---

## 8. Ultra-Low-Power Weather Pill in Top Bar

A frosted glass pill in the top-right bar (e.g. `☀️ 15°C`) showing current temperature and weather conditions:
- **Default Location:** **Wellington, New Zealand**, from `weather_city` in
  [`device/sony-kd49x8000d/config.json`](device/sony-kd49x8000d/config.json); empty asks wttr.in to
  guess from the IP.
- **Zero Ongoing Power / Zero Wakeups:** Runs entirely on-demand with a 45-minute cache in `SharedPreferences`. When you are in YouTube, Netflix, or watching TV, the weather service performs **zero background polling**.
- **Instant Invalidation:** Changing the city immediately invalidates cached data so updates show up without waiting for the 45-minute window to lapse.
- **No API Keys or Paid Accounts:** Queries `wttr.in/Wellington%2C+New+Zealand?format=j1`.
- **Interactive Details:** Clicking or selecting the weather pill with the remote displays an instant Android Toast with the condition, today's high and low, the best chance of rain and how old the reading is, all from the cache it already holds — no second request. On the TV:

  ```text
  Wellington, New Zealand: 15°C, Sunny
  High 15° · Low 13° · rain 12% · updated just now
  ```

  A field the payload does not carry simply drops out, and the age is counted at the click, so a
  cache from 40 minutes ago says `updated 40 min ago`.
- **Configuration:**
  - Toggled with `"show_weather": true/false` in `device.json` or a theme's `config.json`; on by default.
  - The city is `"weather_city": "Wellington, New Zealand"` in the same files.

---

## 9. Couch-Friendly Typography

The header typography has been enlarged and tuned for legibility from living room viewing distances.
It is applied by `ForkHome` at startup, so upstream's `activity_main.xml` stays untouched:
- **Greeting:** `16sp` uppercase Outfit with subtle letter tracking (`GOOD AFTERNOON`).
- **Time Clock:** `52sp` light Outfit with clean AM/PM pill.
- **Date:** `16sp` medium weight Outfit (`TUESDAY 20 OCTOBER`), balanced with 4 top-bar pills without truncation.

---

## 10. Private DNS Settings

- Current mode: `opportunistic` (Automatic fallback mode).
- If your home network router or ISP does not block DoT (port 853), you can enforce strict ad-blocking DNS via:
  ```bash
  TV_HOST=192.168.1.40 tools/venv/bin/python -I tools/tv.py 'settings put global private_dns_specifier dns.adguard-dns.com'
  TV_HOST=192.168.1.40 tools/venv/bin/python -I tools/tv.py 'settings put global private_dns_mode hostname'
  ```
- To revert back if network connectivity drops:
  ```bash
  TV_HOST=192.168.1.40 tools/venv/bin/python -I tools/tv.py 'settings put global private_dns_mode opportunistic'
  ```

---

## 11. Developer Guide: Architecture & Adding New Features

For future pair-programming or agent-driven sessions, follow these architecture patterns and constraints:

### Codebase Organization (`launcher/app/src/main/java/com/gathin/tvhome/`)

The fork keeps its code apart from upstream's, so `git merge upstream/main` only has to reconcile a
handful of one-line `forkHome.*` calls in `MainActivity`. **New fork behaviour belongs in a `Fork*`
file**, not in an upstream one.

| File / Component | Responsibility |
|---|---|
| [`MainActivity.java`](launcher/app/src/main/java/com/gathin/tvhome/MainActivity.java) | Upstream's Home: layout, focus, DPAD key dispatching, idle clock, top bar, hero shelf. The fork's edits are the `forkHome` field and its hook calls, plus a few `fork*` accessors at the bottom. |
| [`Config.java`](launcher/app/src/main/java/com/gathin/tvhome/Config.java) | Upstream's settings: `res/values/config.xml`, overlaid by `device.json` and then by `/sdcard/Android/data/com.gathin.tvhome/files/config.json` (a theme wins on any key both set). One localized patch removes the wallpaper-rotation fields and their parsing (the photo engine owns the background); the rest of the file is upstream's. |
| [`ForkConfig.java`](launcher/app/src/main/java/com/gathin/tvhome/ForkConfig.java) | The fork's own keys (`dock_hide_seconds`, `photo_frame_idle`, `photo_frame_clock`, `wallpaper_shuffle_seconds`, `show_weather`, `weather_city`), from the same `device.json` under a theme's `config.json`. |
| [`ForkHome.java`](launcher/app/src/main/java/com/gathin/tvhome/ForkHome.java) | Everything the fork adds to Home: the photo engine and its EXIF caption, the dock auto-hide, the full photo frame and its Left/Right/OK controls (`frameAction`, pinned by `ForkFrameActionTest`), the weather pill, the larger header type and pill metrics, the Bravia Sync route, the Bluetooth hand-off. |
| [`WallpaperShuffleManager.java`](launcher/app/src/main/java/com/gathin/tvhome/WallpaperShuffleManager.java) | Background photo engine. Scales photos to fit the display (`ScaleType.FIT_CENTER`), decodes `RGB_565` bitmaps on a worker thread at the display's own size (1920×1080 here), performs crossfades, steps forward and back through the last 30 photos at the remote's bidding, pauses the idle countdown when asked, handles EXIF orientation and timestamp captions, and pauses completely when Home is in the background. |
| [`WeatherManager.java`](launcher/app/src/main/java/com/gathin/tvhome/WeatherManager.java) | Ultra-low-power weather pill. Queries `wttr.in`, caches the reading, today's high and low and the chance of rain in `SharedPreferences` for 45 minutes, builds the click's detail line from that cache (age counted at the click), handles manual click refreshes, and runs zero background processes. |
| [`Setup.java`](launcher/app/src/main/java/com/gathin/tvhome/Setup.java) | Keeps `order.txt` mirrored as `setup-order.txt` in the app's external files folder, so a host can pull the tile order before a reinstall, and puts a pushed-back copy in place when the private files are gone. A plain copy, no new format, no permission. |
| [`DockDecoration.java`](launcher/app/src/main/java/com/gathin/tvhome/DockDecoration.java) | Upstream's dock band, plus `setTranslucent` so a photo shows through it (`ForkHome.decorateDock`). |
| [`AppAdapter.java`](launcher/app/src/main/java/com/gathin/tvhome/AppAdapter.java) | Upstream's TV Leanback banner loader, focus scale animations, launch intents. |
| [`AudioSystemEnforcer.java`](launcher/app/src/main/java/com/gathin/tvhome/AudioSystemEnforcer.java) | Connects to Sony's `BraviaSyncService` via IPC (`MSG_CHANGE_PEER_AUDIO_MODE`) to switch audio output to the external sound bar (mode 1) with 3.5s/7s waking delays. When A2DP headphones are connected it keeps mode 0 (TV speakers) so the sound bar stays quiet. `sonyAudioSystemOn` reads the route back from `hdmi_system_audio_control_enabled`. |
| [`AudioRoute.java`](launcher/app/src/main/java/com/gathin/tvhome/AudioRoute.java) | The saved route (`audio_route` in `launcher_settings`): `auto`, `bar`, `tv` or `phones`. `apply` runs where the sound bar used to be forced (boot, screen-on, Home resume) and does what the owner picked; `current` reports what is actually playing, from A2DP plus Sony's flag. |
| [`AudioSyncReceiver.java`](launcher/app/src/main/java/com/gathin/tvhome/AudioSyncReceiver.java) | Broadcast receiver for boot and explicit audio sync intent triggers. |
| [`BluetoothAudioControl.java`](launcher/app/src/main/java/com/gathin/tvhome/BluetoothAudioControl.java) | Reference-counted Bluetooth helper. Reconnects A2DP when bonded headphones power on and swaps Bravia Sync between TV speakers and the audio system as they connect/disconnect. |
| [`InputKeyService.java`](launcher/app/src/main/java/com/gathin/tvhome/InputKeyService.java) | Upstream's opt-in accessibility service for remote hotkeys. This fork's audio hook was moved to `ForkHome`, so the file stays upstream's. |

### The 4 Golden Rules for the Sony Bravia (MT5891 / Low RAM)

1. **Zero Background CPU & Battery Draw:**
   - Any background animation, runnable, or handler must be paused or removed in `onPause()` / `onDestroy()`.
   - Never register persistent background polling, alarms, or wake locks.
2. **RAM Conservation (~1 GB Total Device RAM):**
   - Always decode images with `Bitmap.Config.RGB_565` (2 bytes/pixel instead of 4).
   - Downsample bitmaps to 1080p (`1920×1080`) before loading into memory.
   - Explicitly recycle bitmaps (`bitmap.recycle()`) when discarding replaced wallpapers.
   - Launcher process RSS must remain under ~40 MB.
3. **Non-Blocking UI Thread:**
   - Never perform network requests, disk file scanning, EXIF parsing, or IPC binding directly on the main thread.
   - Use dedicated background worker threads (`Executors.newSingleThreadExecutor()`) and dispatch UI changes via `activity.runOnUiThread()`.
4. **Resilient Defaults & Safe Overlays:**
   - Every feature must have a sensible fallback: upstream's in `res/values/config.xml`, the fork's in
     `ForkConfig`.
   - Malformed `config.json`/`device.json` overlays, missing files, or network dropouts must fail
     silently without crashing the launcher.

### Checklist: How to Add a New Feature

First decide whose feature it is. **A fork feature goes in `Fork*` files and leaves upstream's files
alone; an upstream feature follows upstream's own rules and this fork does not change it.**

For a fork setting or feature:
1. **Add the key to `ForkConfig`:** a field with its default, read from `device.json` and then a theme's
   `config.json`, so no `config.xml` edit is needed.
2. **Implement it in `ForkHome`:** views are built from `res/layout/fork_*.xml` or programmatically, and
   anything that needs upstream state goes through a small `fork*` accessor in `MainActivity`.
3. **Hook it in `MainActivity`:** one line in `onResume`/`onPause`/`onDestroy`/`dispatchKeyEvent`, or
   next to the code it replaces, never a copy of upstream's logic.
4. **Document it:** `README_DEVICE.md`, and `themes/README.md` only when a theme may set the key. Put
   this TV's value in [`device/sony-kd49x8000d/config.json`](device/sony-kd49x8000d/config.json).
5. **Keep the APK under the 480 KB gate** (491,520 B): `stat -c %s app/build/outputs/apk/release/app-release.apk`.
6. **Build, deploy & verify:**
   ```bash
   TV_HOST=192.168.1.40 INPUT_KEY_SERVICE=1 launcher/build-and-install.sh
   TV_HOST=192.168.1.40 ./tools/venv/bin/python3 tools/tv.py 'screencap -p /sdcard/screen.png' && TV_HOST=192.168.1.40 ./tools/venv/bin/python3 tools/tv.py --pull /sdcard/screen.png current_screen.png
   ```

---

## 12. Verification Artifacts & Screenshots

All screenshots taken directly from your Sony TV during installation, audio testing, and wallpaper verification are stored in `backup/` and the root workspace:

- `stock-home.png` — Original stock home screen with sponsored rows and recommendations.
- `batch1.png` to `batch4.png` — Progressive debloating batches.
- `launcher_first_open.png` — Fresh launch of the Apple TV 4K-style native launcher.
- `current_home.png` — Active home screen showing YouTube focus, dynamic red glow, Outfit typography, and frosted pills.
- `nav_right_jellyfin.png` — D-pad navigation to Jellyfin with dynamic blue glow.
- `nav_down_grid.png` & `nav_down_scroll.png` — 4-column app grid scrolling smoothly upwards.
- `nav_up_topbar.png`, `nav_topbar_left_end.png`, `nav_topbar_right_end.png` — Sticky top bar boundary check.
- `inputs_dropdown.png` — Compact frosted Inputs menu showing HDMI 1–4, Video 1–2, and Live TV.
- `launch_yt_app.png` & `return_home_from_yt.png` — Verified launching apps and instantaneous Home button return.
- `screen_fresh1.png` — Fresh wake with family photo wallpaper and legible white UI scrim.
- `screen_fresh2.png` — Automatic idle crossfade to next family photo.
- `screen_notint.png` — Pure natural colors with ambient theme tinting removed.
- `screen_translucent_dock.png` — Translucent glass dock band with lowered position, letting photos show through.
- `screen_nav_right.png` — D-pad navigation across the translucent dock.
- `current_screen.png` — Live production screenshot showing Wellington weather pill (`☀️ 15°C`), enlarged living-room typography, and 15-second family photo shuffle.

---

## 13. Bluetooth Headphones (Re-pairing & Reconnecting)

The TV uses **Plantronics BackBeat Pro 2** (`PLT BB PRO 2`), MAC address
`E4:22:A5:BD:0C:91`.

Sony's built-in **Settings → Remotes & Accessories → Add accessory** screen on this
firmware never leaves “Searching for accessories…” and does not list classic
Bluetooth headphones. The headphones were paired with the small **BT Pair** helper
(`com.gless.btpair`), which is already installed on the TV. Keep that helper
installed: it is only needed for pairing/re-pairing, not for daily reconnects.

> [!IMPORTANT]
> Do **not** clear Bluetooth data or “Forget all devices” on the TV. That also
> unpairs the Bluetooth remote control.

### Normal reconnect (automatic)

The launcher handles this automatically:

- `BluetoothAudioControl` listens for the headphones' Bluetooth ACL connection and
  starts A2DP when they power on.
- The TV's A2DP priority for the headphones is set to `1000` (auto-connect), so
  they also reconnect after a TV reboot or when Bluetooth is turned back on.
- While the headphones are connected, Bravia Sync is kept on **TV speakers**, so the
  LG sound bar stays silent. With the audio route on **Auto** the sound bar comes back
  when they disconnect; a manual `TV speakers` or `Headphones` choice stays where it was
  put until you pick `Auto` (section 5).

### If they do not reconnect when powered on

1. **Check the phone.** The BackBeat Pro 2 supports multipoint. If it is still
   connected to a phone or tablet, the TV cannot take it. Turn Bluetooth off on the
   phone, or disconnect the headphones from the phone first.
2. **Reconnect manually with BT Pair.** Open **BT Pair** on the TV and select
   `PLT BB PRO 2`, or run:

   ```bash
   TV_HOST=192.168.1.40 tools/venv/bin/python -I tools/tv.py \
     'am start -n com.gless.btpair/.MainActivity --es pair_mac E4:22:A5:BD:0C:91'
   ```

   Wait a few seconds. The app scans, finds the already-bonded headphones and calls
   A2DP connect.

### Pairing again from scratch

Use this only if the headphones were unpaired (for example, after “Forget all
devices” or a TV factory reset).

1. Put the headphones in pairing mode (hold the power button until the LED
   flashes).
2. Start BT Pair with the headphone MAC:

   ```bash
   TV_HOST=192.168.1.40 tools/venv/bin/python -I tools/tv.py \
     'am start -n com.gless.btpair/.MainActivity --es pair_mac E4:22:A5:BD:0C:91'
   ```

3. After roughly 10–15 seconds, the Sony **Bluetooth pairing request** dialog
   appears. Select **Pair** with the remote. If you are automating it over ADB, the
   button is around screen coordinate `1244 540`. If the dialog disappears before you
   select **Pair**, run the command again; it only stays up for about 20 seconds.
4. Re-pairing resets the A2DP priority. Set it back to auto-connect:

   ```bash
   TV_HOST=192.168.1.40 tools/venv/bin/python -I tools/tv.py \
     'settings put global bluetooth_a2dp_sink_priority_E4:22:A5:BD:0C:91 1000'
   ```

5. Press **Home** and test. If the sound bar is still audible, force TV speakers:

   ```bash
   TV_HOST=192.168.1.40 tools/venv/bin/python -I tools/tv.py \
     'am broadcast -n com.gathin.tvhome/.AudioSyncReceiver -a com.gathin.tvhome.ACTION_SYNC_AUDIO --ei mode 0'
   ```

### Check the connection

```bash
# A2DP state and active device
TV_HOST=192.168.1.40 tools/venv/bin/python -I tools/tv.py \
  'dumpsys bluetooth_manager | grep -A4 "Profile: A2dpService"'

# Active Android audio route
TV_HOST=192.168.1.40 tools/venv/bin/python -I tools/tv.py \
  'dumpsys audio | grep -E "mBluetoothName|Devices:" | tail -6'
```

A healthy connection shows:

- `mActiveDevice: E4:22:A5:BD:0C:91`
- `StateMachine: name=A2dpStateMachine state=Connected`
- `mBluetoothName=PLT BB PRO 2`

The Bravia Sync log should show `Speaker setting change to -> tv_speakers` while the
headphones are connected, and `-> audio_system` after they disconnect.

### If audio comes out of both headphones and the sound bar

The launcher should prevent this. If it happens, force TV speakers with the mode `0`
broadcast above and check that the headphones show as the active A2DP device. If the
sound bar is still audible, change the TV's **Speakers** setting to **TV speakers**
in the TV settings.
