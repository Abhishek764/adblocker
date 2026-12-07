# AdBlocker

A free Android ad blocker that works across every app, with an ad-free YouTube player built in.

## How it works

- **System-wide DNS filtering.** A local `VpnService` routes only DNS into a tunnel. Each query is checked against
  about 350,000 ad and tracker domains (HaGeZi Pro and the AdGuard DNS filter by default; OISD and StevenBlack optional).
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

## Limits

- Apps that serve ads from their own content domains, or over their own DNS-over-HTTPS, can't be filtered by DNS.
- Android allows only one VPN at a time.
- Google blocks sign-in inside embedded browsers, so the ad-free YouTube player is signed out.

## Build

Requirements: Android Studio (or JDK 17 and the Android SDK with platform 37.1).

```bash
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Release builds are minified. Sign them with your own keystore.

The UI is Jetpack Compose with a custom "liquid glass" look (`app/src/main/kotlin/dev/adblocker/ui/Glass.kt`).
