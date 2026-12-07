# Android Ad Blocker: Plan

## Status (2026-12-05)

**Built and tested on the emulator (Pixel, API 37):**
- **DNS blocker.** A local VPN routes only DNS traffic. It loads about 354k domains from the HaGeZi Pro and AdGuard DNS lists, blocks ad domains hidden behind a site's own subdomain (CNAME), and stops apps that hard-code their own DNS server. It has a live log that shows which app made each query, with one-tap Block/Allow.
- **Ad-free YouTube player** (`YouTubeActivity`). A WebView loads m.youtube.com, and a script that runs before YouTube's own code strips ad data, the way uBlock Origin's json-prune does. Ad request paths are blocked, ad elements are hidden with CSS, and a fallback skipper handles ads that still get through. It opens from youtube.com/youtu.be links and from Share → "Watch ad-free".

**What the emulator tests showed:**
- In the official YouTube app (21.18.164) with the DNS blocker on, the only ad-specific domain YouTube used was `googleads.g.doubleclick.net`, which was blocked. The "Sponsored" card still showed, because it arrived through `youtubei.googleapis.com` and `i.ytimg.com`, the same servers as normal content. So DNS blocking cannot clean the YouTube app.
- On the same video, our player removed the sponsored entry from YouTube's data (`removed 1 ad entries`) and the card did not show.

**AdGuard 4.16.1, from a look at its manifest and libraries:**
- A closed native engine (`libadguard-core.so`) sends all traffic, not just DNS, through its VPN.
- Its DNS engine (`libadguard-dns.so`, DnsLibs) and its Rust filter-list manager are open source.
- It keeps itself alive with boot start, a battery-optimization exemption and a `systemExempted` foreground service.
- Its filtering of encrypted HTTPS hits the same limit we do: without root, apps that ignore user-installed certificates can't be filtered.

**Next:** keep-alive (boot start, battery exemption, systemExempted), a per-app exclude list, then the full-traffic mode with a firewall.

## 0. No reverse engineering needed

Brave's ad-blocking engine is open source. It is **adblock-rust** (github.com/brave/adblock-rust, MPL-2.0). Brave Android runs it inside Chromium through JNI. We can use the same crate as a library. MPL-2.0 lets us ship it in our own app, closed or open source. The only requirement: changes to adblock-rust's own files must be published.

Most of the work is in two other places:
1. **Getting traffic to the engine.** Brave is a browser, so every request passes through it. A normal Android app sees none of another app's traffic.
2. **Keeping filter lists current.** YouTube changes its ad delivery about every week, and community lists (uBlock Origin, EasyList, AdGuard) keep up with those changes.

## 1. Hard limits (read before building)

| Target | Can we block ads? | Why |
|---|---|---|
| Ads in websites (any browser) | Yes, mostly | DNS filtering blocks ad and tracker domains. |
| Ads in most apps (games, news, etc.) | Yes, mostly | These SDKs load ads from separate domains (doubleclick, applovin, unity3d, etc.), so DNS blocking works. |
| **YouTube app ads** | **No, not with DNS/VPN** | Ads and videos come from the same hosts (`googlevideo.com`, `youtubei.googleapis.com`). Blocking those hosts breaks video playback too. |
| YouTube ads inside **our own** browser/WebView | **Yes**, the way Brave does it | We control the page. We can block requests, hide elements with cosmetic filters, and inject scriptlets that strip ad data from the player response (`json-prune`, `set-constant`). |
| HTTPS MITM for all apps | No | Since Android 7, apps ignore user-installed CA certificates. It would need root, and it is a security risk. |

**Brave can't block ads in the YouTube *app* either.** It blocks them only on youtube.com inside Brave. We get the same result by shipping our own YouTube viewer.

**Distribution.** Google Play policy (Device & Network Abuse) bans apps that block or interfere with ads in other apps. Blocking YouTube ads also breaks YouTube's Terms of Service. We distribute through GitHub Releases, F-Droid, or sideloading. This is how AdAway, Blokada (full version), and ReVanced are distributed.

## 2. Product = two parts

### A. System-wide DNS blocker (all apps)
- A local `VpnService`. It routes only DNS traffic, not all traffic, so there is no battery or speed cost.
- Blocked domain → reply `0.0.0.0` / NXDOMAIN. Allowed domain → forward to the upstream resolver (DoH: Cloudflare or Quad9).
- Covers in-app ad SDKs, trackers, and website ads in other browsers.

### B. Built-in browser with YouTube mode (works like Brave)
- WebView-based browser. It opens `m.youtube.com` by default, plus a general browsing mode.
- Network blocking: `WebViewClient.shouldInterceptRequest` → adblock-rust `check_network_urls`.
- Cosmetic filtering: CSS selectors from adblock-rust `url_cosmetic_resources` and `hidden_class_id_selectors`.
- Scriptlets: injected at **document start** with `WebViewCompat.addDocumentStartJavaScript` (androidx.webkit). These must run before YouTube's own JS, which is why we inject at document start.
- Extras: background playback (media session plus a foreground service), picture-in-picture, and SponsorBlock (public API, optional).

## 3. Architecture

```
app/ (Kotlin, Jetpack Compose, Material 3)
├── :app            UI: dashboard (on/off, blocked count), lists, allowlist, logs
├── :core-engine    Kotlin wrapper around the Rust lib
├── :vpn            VpnService, DNS packet parse/forward, per-app bypass
├── :browser        WebView browser, YouTube mode, scriptlet injector
├── :filters        list download/update (WorkManager, ETag/If-Modified-Since)
└── rust/adblock-ffi
      ├── adblock = "<latest>"  (brave/adblock-rust)
      ├── uniffi              (auto-generates Kotlin bindings)
      └── built with cargo-ndk → arm64-v8a, armeabi-v7a, x86_64 .so
```

### Rust FFI surface (UniFFI)
```rust
fn engine_new(lists: Vec<String>, resources_json: String) -> Arc<Engine>;
fn engine_serialize(e) -> Vec<u8>;           // cache compiled engine → fast cold start
fn engine_deserialize(bytes) -> Arc<Engine>;
fn check_request(e, url, source_url, request_type) -> BlockResult; // matched, redirect, important
fn cosmetic_for_url(e, url) -> CosmeticResult;  // hide selectors, injected_script
fn hidden_selectors(e, classes, ids, exceptions) -> Vec<String>;
```

### DNS path (fast domain lookup)
adblock-rust works on full URLs. DNS has only a hostname. So:
- Build a separate **domain trie / HashSet**. Sources: hosts and DNS lists (AdGuard DNS filter, OISD, StevenBlack) and `||domain^` rules from EasyList.
- Wildcard parent match: `ads.example.com` is checked against `example.com`.
- Keep it in Rust or Kotlin with an mmap'd sorted array to save memory (lists hold more than 1M domains).

### VPN details
- `Builder().addAddress("10.111.222.1", 32).addDnsServer("10.111.222.2").addRoute("10.111.222.2", 32)`, which routes **only** the fake DNS IP into the tunnel.
- Read UDP/53 packets from the TUN fd, parse with a small DNS parser (or `pcap4j`/`dnsjava`), then answer or forward with `protect()`-ed sockets.
- Edge cases:
  - Android **Private DNS** (DoT) bypasses the tunnel. Detect it and ask the user to turn it off.
  - Chrome's built-in DoH bypasses it too. Handle with the same prompt, or block known DoH endpoints.
  - IPv6 DNS: add an IPv6 fake DNS address as well.
  - Only one VPN can run at a time, so this conflicts with a real VPN.
  - Always-on VPN plus boot receiver.
  - Per-app bypass with `addDisallowedApplication`.

## 4. Filter lists (defaults)
| Purpose | Lists |
|---|---|
| Browser / YouTube | EasyList, EasyPrivacy, uBlock filters, uBlock filters – Quick fixes, uBlock Badware, Brave's own lists (`brave/adblock-lists`) |
| Scriptlet resources | uBO `resources` → `scriptlets.js` converted to the adblock-rust resources JSON format (adblock-rust's `assemble_web_accessible_resources` / `resources` feature) |
| DNS | AdGuard DNS filter, OISD (small/big), StevenBlack hosts |

- Lists are downloaded at runtime, not bundled. This keeps the APK small and avoids GPL/CC-BY-SA license mixing.
- Updates: WorkManager every 24h. YouTube quick-fix lists can be checked every 6h.
- Ship a small **remote config** JSON on GitHub with a list of URLs and emergency YouTube rules. When YouTube breaks the blocker, we can push a fix without an app update.

## 5. Phases

| Phase | Deliverable | Est. |
|---|---|---|
| 1 | Rust FFI crate: adblock-rust + UniFFI, cross-compiled to Android. Unit tests run against EasyList samples. | 3–4 days |
| 2 | Android skeleton: Compose UI, `:core-engine` loads lists, engine serialize cache | 2–3 days |
| 3 | DNS VPN blocker: tunnel, DNS parse/forward, domain trie, stats, allowlist, boot start | 1–1.5 wk |
| 4 | WebView browser: network blocking + cosmetic CSS | 4–5 days |
| 5 | YouTube mode: document-start scriptlets, uBO quick fixes, background play, PiP | 1–1.5 wk |
| 6 | Filter updater + remote config + logs screen ("what got blocked") | 3–4 days |
| 7 | Hardening: battery, memory (<80 MB), crash reporting, Private DNS detection, release build on GitHub/F-Droid | 1 wk |

Total: ~6–7 weeks for one developer.

## 6. Tech stack
- Kotlin 2.x, Jetpack Compose, Hilt, Coroutines/Flow, DataStore, Room (block log), WorkManager
- androidx.webkit (document-start scripts, `WebViewFeature` checks)
- Rust stable + `cargo-ndk` + `uniffi`, Gradle task (`rust-android-gradle` or a custom Exec task)
- minSdk 26, targetSdk latest

## 7. Reference projects (open source, study these)
- **brave/adblock-rust**: the engine
- **brave/brave-core**: `components/brave_shields`, to see how Brave wires the engine to the browser (cosmetic + scriptlet flow)
- **RethinkDNS** (Apache-2.0): best VpnService DNS firewall reference
- **Blokada 5** (MPL-2.0) and **personalDNSfilter**: VPN DNS blocking
- **AdAway** (GPL-3.0): hosts and VPN approach
- **uBlock Origin** `assets/resources/scriptlets.js`: the YouTube scriptlets

## 8. Risks
- **YouTube arms race.** Rules break about every week. The remote config plus fast list updates reduce this, and only these can.
- **WebView vs Chromium.** No extension APIs, and `shouldInterceptRequest` doesn't see POST bodies. Brave has deeper hooks than we do. Expect about 90% of Brave's YouTube blocking, not 100%.
- **Play Store ban.** We can't publish there, so the plan uses sideload/F-Droid from day one.
- **Legal.** This is for personal use and learning. Blocking ads goes against YouTube's ToS. Account action is rare but possible.

## 9. Open decisions
1. Scope: both parts (DNS + browser), or DNS-only first?
2. Open source (needed for F-Droid) or private?
3. YouTube viewer: WebView + scriptlets (Brave-like, recommended), or a NewPipeExtractor-based native player (no ads at all, but GPL-3.0 and more fragile)?
