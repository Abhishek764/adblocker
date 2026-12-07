# AdBlocker

A free Android ad blocker that works across every app, with an ad-free YouTube player built in.

- **Tiny:** the release APK is about 130 KB.
- **Fast:** the 340,000-rule blocklist loads from a compiled cache in under 0.1 s, even on a 2014 phone.
- **Runs on Android 5.0 (2014) and newer,** up to Android 16.

## How it works

- **System-wide DNS filtering.** A local `VpnService` routes only DNS into a tunnel. Each query is checked against
  about 340,000 ad and tracker domains (HaGeZi Pro and the AdGuard DNS filter by default; OISD and StevenBlack optional).
  Blocked names get `0.0.0.0`, and everything else goes to your DNS server (1.1.1.1 by default). App traffic itself
  never passes through the tunnel, so speed and battery are unaffected.
- **CNAME uncloaking.** A response whose alias chain leads to a blocked domain is blocked too.
- **DNS-bypass protection.** Queries sent straight to well-known public resolvers (Google, Cloudflare, Quad9…) are caught.
- **Per-app control.** The live log shows which app asked for which domain. Tap an entry to block or allow it, or turn
  filtering off for an app that breaks.
- **YouTube without ads.** The YouTube app gets its ads from the same servers as its videos, so no DNS blocker can
  remove them. Open a video in AdBlocker instead (tap **Share → Watch ad-free** in the YouTube app): the built-in player
  strips ad data from the page before it loads, blocks ad requests and keeps playing in the background.
- **Keeps running.** Restarts after a reboot or an update, and supports Android's Always-on VPN.

## Why it is fast

- The UI uses plain Android Views (no Compose, no AppCompat), so there is almost no code to load at startup.
- Domains are stored as sorted 64-bit hashes and matched by binary search: no strings are kept in memory.
- The compiled rule set is cached on disk and reloaded with one bulk read. It is rebuilt only when a list or a rule changes.
- Decorative animation is switched off on low-memory phones.

## Install

1. Download `AdBlocker-<version>.apk` from the Releases page.
2. Open it on the phone and allow installing from this source when Android asks.
3. Open AdBlocker, tap the power button and accept the VPN request.

## Limits

- Apps that serve ads from their own content domains, or over their own DNS-over-HTTPS, can't be filtered by DNS.
- Android allows only one VPN at a time.
- Google blocks sign-in inside embedded browsers, so the ad-free YouTube player is signed out.
- On Android 5–6 the YouTube player depends on the phone's System WebView. Update it from the Play Store; a very old
  WebView may not play current YouTube. System-wide blocking works regardless.

## Build

Requirements: Android Studio (its bundled JDK) and the Android SDK with platform 37.1.

```powershell
# Windows: point Gradle at Android Studio's JDK
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat testDebugUnitTest lintDebug assembleRelease
```

Release builds are minified with R8. To sign them, create `keystore.properties` in the project root (it is git-ignored):

```properties
storeFile=C:/path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

Without that file the release APK is built unsigned.
