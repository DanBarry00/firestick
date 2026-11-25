# Fire Stick custom UI project

Device: **Fire TV Stick 4K Max (1st gen, 2021)**: FCC K2R2TE, USB ID `1949:0611 AFTKA`, serial G071R209311600WQ.
Runs Fire OS 7 (Android 9 / API 28) on a MediaTek MT8696 with 2 GB RAM, Wi-Fi 6 and Bluetooth 5.0.

## Layout
- `tools/platform-tools/`: Google's adb/fastboot (no sudo needed)
- `scripts/connect.sh [ip]`: connect over USB, or over Wi-Fi if you give an IP
- `scripts/scan.sh`: full device inventory written to `scan/<timestamp>/`
- `scripts/install-apk.sh <apk>`: sideload an APK
- `scripts/adblock.sh on|off|status`: system-wide DNS ad blocking (Private DNS)
- `apks/`: put APKs here (Steam Link, etc.)
- `tools/jdk`, `tools/android-sdk`, `tools/gradle`: local build toolchain (JDK 21, SDK 34, Gradle 8.11)
- `launcher/`: the custom home screen app (`com.firestick.home`, plain Kotlin + Android Views, no dependencies)
- `scripts/launcher.sh`: build, install and enable the home screen (`off` turns the Home redirect off)
- `scripts/set-album.sh <link>`: connect a Google Photos shared-album link to the slideshow
- `scripts/smoke.sh [home|games|all]`: behaviour check on the real TV. `home` (17 checks): cursor start, fade to All
  apps and back, Back/Menu, Home from another app and from Amazon's home. `games`: opens and starts every game from
  the Games screen and checks for crashes. Needs the remote awake (press any button). Run before and after changes.
- `scripts/helper.sh [ip]`: start the instant-Home helper (run once after each reboot of the stick; launcher.sh runs it too)

## Custom home screen (launcher/)
- Photo slideshow fills the screen, with a clock. Reads a *shared* Google Photos album link and re-checks it every 6 hours.
- Menu bar under the slideshow: Settings, **Home** (cursor starts here), Games, Screen Share, Fire TV Home (house on fire:
  opens Amazon's home screen and leaves it alone until you press Home), then the pinned apps (Settings → ★ Pin, up to 6).
- Scroll down for **All apps**. Order/list in Settings (or the ≡ Menu button). Tiles for apps that aren't installed open the Appstore page.
- Games (15): Pong, Snake, Light Trails, Air Hockey, Tank Duel (8 maps), Paint Grab, Brick Smash,
  Balloon Drift, Gem Merge, Sky Shoot (2-player bird shooting), Squad Siege (turn-based artillery, 2–6 teams of 3,
  destructible terrain), Boomtown (property board game, 2–6), Chess, Checkers,
  Four in a Row. "+ Add a game" (or Settings → Games menu) adds any installed app, e.g. Appstore games, to the
  Games screen; ≡ on an added app removes it. Action games: one controller per player; solo plays the computer. Turn-based games: pass the
  controller; the start screen sets players (▲▼) and computer players (◀▶). Squad Siege's map is 96×36 with a
  following camera, minimap and look-around (right stick, or X / the remote's ≡). Shared code: GameKit.kt
  (GameStyle colours; panel/cursorBox/glossyCircle/gradientRect/woodBoard/drawHints helpers)
  (frame loop, input → players, colours, ArcadeView menu/pause/game-over flow).
- **Remote Home button**: Fire OS 7.7 handles Home itself and then blocks other apps from opening screens for 5 s.
  - `ShellDaemon` (helper process running as the adb shell user, which is exempt) watches /dev/input for Home and opens
    our screen right away. Fire OS blocks apps from opening adb themselves (connections to :5555 from apps are dropped,
    even via the LAN IP), so the PC has to start it: `scripts/helper.sh` after each reboot of the stick.
  - Fire OS switches the Home service off if the app is force-stopped. launcher.sh grants WRITE_SECURE_SETTINGS so
    the app turns it back on whenever the home screen opens or the stick boots (`ensureHomeRedirectEnabled`).
  - Without the helper: `HomeRedirectService` sees Amazon's home appear and covers it with a snapshot of ours
    (accessibility overlay) until the delayed start goes through (~4 s).
- **Controller square button** (left face button = BUTTON_Y, via accessibility key filter): goes home. The centre
  button does nothing. In Steam Link/Moonlight both pass through to Steam (leave with the remote's Home).
- Slideshow photos are fitted whole (no crop) over a blurred copy of themselves.
- Windows mirroring: Screen Share button on the TV, then Win+K on the PC (built-in Miracast).
- Port 853 (DNS-over-TLS) is blocked on this network, so `adblock.sh on` breaks DNS. Use plain AdGuard DNS
  (94.140.14.14 / 94.140.15.15) instead, set in the Fire TV's Wi-Fi advanced settings.

## One-time setup on the TV
1. Settings → My Fire TV → About → click the device name 7 times. This unlocks Developer Options.
2. Settings → My Fire TV → Developer Options → turn **ADB debugging** ON. Also turn on "Apps from Unknown Sources" (or allow it per app).
3. Run `scripts/connect.sh` and accept the RSA prompt on the TV. Then run `scripts/scan.sh`.
   (For Wi-Fi: find the IP under About → Network, then run `scripts/connect.sh <ip>`.)

## Plan
1. **Custom UI**: build our own Android TV launcher app (Leanback/Compose for TV). It lists every installed app, including Netflix, and we design the look ourselves. Amazon's launcher stays installed underneath.
   An accessibility service catches the Home button and opens our launcher instead of Amazon's. This depends on the firmware build, so check it in the scan.
2. **Controllers**: pair two BT gamepads under Settings → Controllers & Bluetooth Devices → Game Controllers. The launcher will be fully D-pad/gamepad navigable.
3. **Steam Link**: sideload the Android TV APK. Moonlight (on the Amazon Appstore) with a Sunshine host is the fallback.
4. **Ad blocking**, in layers:
   - The custom launcher removes Amazon's home-screen ad banners and sponsored rows.
   - `scripts/adblock.sh on` blocks ad and tracking domains system-wide with no app running.
     It can't strip ads that come from the same servers as the content, such as YouTube video ads and ads on ad-supported Netflix/Prime tiers.
   - For YouTube, sideload SmartTube, which blocks ads and SponsorBlock segments.
   - If an app breaks, `scripts/adblock.sh off`. Moving to NextDNS or self-hosted AdGuard Home lets you allowlist domains.
