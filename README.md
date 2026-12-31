# Invoke Mobile — your self-hosted InvokeAI 7, in your pocket

A focused Android app (Kotlin · Jetpack Compose · Material 3) that opens your own
**InvokeAI 7.0.2** web interface in a hardened, full-screen WebView — plus the phone conveniences
the desktop UI can't give you:

| | |
| --- | --- |
| 🖥 **Complete Invoke web UI** | Workbench, Canvas, Workflows, Gallery, video — JavaScript, DOM storage, cookies and WebSockets all on, so you stay signed in |
| 🏠 **Server profiles + auto-switch** | Home IP and Tailscale side by side; the app probes reachability and fails over automatically |
| 🔒 **HTTPS only** | Plain HTTP is refused everywhere; SSL errors are never ignored; your Caddy root CA is trusted via system + user CAs |
| 📤 **Share into Invoke** | Share any image/video from any app — it uploads through Invoke's real API into your gallery |
| 🖼 **Save & share media** | Authenticated + `blob:` downloads to `Pictures/Invoke` and `Movies/Invoke`, batch-save a whole page, share with one tap |
| 🔔 **Real generation notifications** | Native Socket.IO connection to Invoke's event stream — notified when a batch completes or fails (foreground monitor for background delivery) |
| 🖐 **Canvas-friendly** | App controls never cover Invoke's UI; drawer never steals edge swipes; pinch-zoom stays off so Canvas keeps its own gestures |
| 🌍 **English + العربية** | The app's own screens translate and switch to RTL automatically |
| 🔐 **Optional fingerprint lock** | Real BiometricPrompt (screen-lock fallback on Android 11+), re-locks whenever you leave the app |

---

## Quick start (no Android knowledge needed)

1. **Get the APK** — go to **[Releases](../../releases)** → **v1.0.0** → **Assets** →
   download **`invoke-mobile-debug.apk`** and open it on your phone (Android asks to allow
   installs once). The APK on the release is refreshed automatically on every push to `main`.
   Prefer a freshly-built one? **Actions** → latest **Build** run → **Artifacts** →
   `invoke-mobile-debug-apk` (or `invoke-mobile-release-apk` if a signed release is configured).
2. **Connect** — the first screen asks for your server address (**https only**), e.g.
   `https://192.168.1.10:9090` or your Tailscale address `https://mybox:8443`
   (subpaths like `https://example.com/invoke` work too), tap **Test connection**, then add your
   second profile and leave **automatic switching** on.
3. **Sign in inside the web UI** (multiuser mode). Tokens stay in Invoke's own storage; the app
   keeps refreshed tokens in Android *encrypted* storage for its native calls — never exposed to
   web JavaScript.

### Using a Caddy / private CA?

Install the CA on the phone (Settings → Security → **Install a certificate** → CA certificate).
The app's network security config trusts **system + user CAs**, so WebView, uploads and downloads
all validate. Certificate errors are shown, never bypassed.

---

## Native screens — a real app, not just a page

The app has four tabs. Three are **native Android screens** that talk directly to your server's
REST API (no web page rendering — fast, touch-first, works while the web page does something else):

| Tab | What it does | Server API it uses |
| --- | --- | --- |
| **Home** | Dashboard: server status, live queue summary (running / pending / completed / failed), recent outputs strip, quick actions into every Invoke tool | `GET /api/v1/queue/default/status`, `GET /api/v1/gallery/items/`, `GET /api/v2/models/` |
| **Generate** | Full native txt2img for **every model family InvokeAI 7.0.2 supports** — the 18 local families (SD 1.5 / SD2 / SDXL + Refiner, SD3, FLUX.1, FLUX.2 dev/Klein, FLUX.3, CogView-4, ERNIE-Image, Qwen-Image, Qwen-Image 2.1, Z-Image, Ideogram 4, Krea-2, Anima, MOSS-Image, MiniMax H3-Image, Wan) plus the hosted external providers (OpenAI, Gemini, Seedream, MiniMax, AlibabaCloud, AtlasCloud). Each graph is built **node-for-node like the web frontend's** `GRAPH_BUILDERS` (same node types, ids, fields and edges) and submitted to the queue the same way (`enqueue_batch` + acknowledge, `destination: gallery`). Model/VAE/text-encoder/scheduler pickers load from your server; only the selected family's settings appear; missing required components are named. LoRAs with weights, ControlNet, IP-Adapter / Redux / Kontext / edit reference images from your phone, seed + image count, **live progress with preview from the socket events**, cancel by batch, results on screen (saved to the Gallery automatically), and last settings remembered per model family | `GET /api/v2/models/`, `GET /api/v2/models/capabilities`, `POST /api/v1/queue/default/enqueue_batch` (+ `/acknowledge`), `PUT /api/v1/queue/default/cancel_by_batch_ids`, `POST /api/v1/images/upload`, socket `invocation_progress` / `invocation_complete` |
| **Gallery** | Your library as a native grid: infinite scroll, **pull to refresh**, Images/Videos/Starred filters, **search and sorting**, **boards** (choose, create, rename, move images into them), **multi-select** (long-press) with star / move / delete / save / share, **upload from your phone** via the photo picker, and a full-screen viewer with **swipe, pinch zoom, video playback and generation details** (model, steps, CFG, seed, prompt…) fetched from the image's metadata + workflow | `GET /api/v1/gallery/items/`, `GET/POST/PATCH /api/v1/boards/`, `POST /api/v1/board_images/batch`, `POST /api/v1/images/delete`, `POST /api/v1/videos/delete`, `star`/`unstar` (images + videos), `/images/i/{n}/metadata`, `/images/i/{n}/workflow` |
| **Queue** | Live queue list, auto-refreshing: cancel an item, clear the queue, pause/resume the processor | `GET /api/v1/queue/default/list_all`, `…/status`, `PUT …/cancel`, `…/clear`, `…/processor/pause\|resume` |
| **Invoke UI** | The **complete Invoke web page** — Canvas, workflow editor, models manager, everything, exactly as in the browser | full WebView |

Quick actions on Home (Generate, Canvas, Upscale, Video, Workflows, Models) jump into the web page
at exactly that tool — the app "hooks" into the page without ever losing a feature it has.

**Login:** single-user servers (the common self-hosted setup) need nothing. If your server runs in
multiuser mode, the app opens its own **sign-in screen** (also reachable from the gallery's menu):
enter the same email and password as the Invoke web page — the token is stored encrypted and sent
with every API request and image load. Credentials saved in the server form are used to sign in
automatically on connect.

**Honest note:** the Canvas and the node/workflow editor remain web-powered inside the app. They are
desktop-class tools; a native rewrite would fake them, so instead the real page stays one tap away.

## What the shortcuts do (mapped to Invoke 7.0.2's real routes)

| Shortcut | Opens |
| --- | --- |
| Generate | `#/app?intent=generate` — Workbench in Compose layout |
| Canvas | `#/app?intent=canvas` — Workbench in Edit layout |
| Gallery | `#/` — the Launchpad, which shows your recent outputs |
| Workflows | `#/app?intent=workflow` — Workbench in Automate layout |
| Upscale | `#/app?intent=upscale` |
| Video | `#/app?intent=video` |
| Models | `#/models` — model manager |
| Queue | `#/app` — the Workbench, where the queue panel lives |

Shortcuts navigate **in-page** (hash routes, no reload), so your socket connection and open work
survive every tap. Invoke has no standalone routes for Gallery or Queue — the table above reflects
that honestly rather than faking it.

## Phone features

- **Upload** — tap any file input in Invoke; the native chooser offers gallery/files **and camera
  capture**, with multi-select. Uploads go to `POST /api/v1/images/upload` / `videos/upload`.
- **Share target** — share from any app → *Invoke Mobile* → uploaded. Sharing an https *link* to
  your own server opens it in the app instead of the browser.
- **Save media** — Invoke's download buttons work; `blob:` URLs are fetched by the page itself and
  passed to the native bridge; the ⋮ menu's **Save media on page** batch-saves every image/video
  currently rendered. Images → `Pictures/Invoke`, videos → `Movies/Invoke` (Android 10+; on 8/9
  the app saves privately and offers Share — no storage permission requested).
- **Notifications** — the app listens to Invoke's real Socket.IO stream (`ws/socket.io`, token
  handshake, `subscribe_queue`) and notifies on completion/failure. The optional **background
  monitor** (Settings) keeps that connection alive as a foreground service while the app is closed.

### Android background limits — the honest version

Invoke has no push server, so nothing can *push* to your phone. Android also restricts background
work (Doze, App Standby, battery saver). This app therefore: (1) listens while the app is open,
(2) optionally runs a foreground service (visible notification, `dataSync` type) that Android
permits, and (3) holds a partial wake lock. For the most reliable notifications, exempt the app
from battery optimization (App info → Battery → **Unrestricted**). If the server is unreachable,
no notification can arrive — that's physics, not a bug.

## Display modes

⚙️ **Reload · Full screen · Pinch zoom (off by default — Canvas keeps its gestures) · Desktop
width · Landscape · RTL** — all in the top bar menu / settings. Back button walks web history
first. External links open your normal browser. Offline → clear screen with Retry. Tablets get
the full-width layout; the drawer carries every shortcut.

## Build it yourself

```bash
git clone https://github.com/aswew2432/invoke_mobile && cd invoke_mobile
./gradlew assembleDebug        # APK at app/build/outputs/apk/debug/
./gradlew testDebugUnitTest lintDebug   # tests + lint (what CI runs)
```

Pinned toolchain: Gradle 8.13 · AGP 8.13.0 · Kotlin 2.2.10 · Compose BOM 2025.09.00 · JDK 17 ·
compileSdk/targetSdk 36 · minSdk 26.

**Signed releases (optional)** — set the GitHub Secrets `KEYSTORE_BASE64` (base64 of your
keystore), `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`; the `release` job then produces a
signed APK artifact. The keystore file is never committed (`*.keystore` is git-ignored).

```bash
keytool -genkeypair -v -keystore invoke-release.keystore -alias invoke -keyalg RSA -keysize 2048 -validity 10000
base64 -w 0 invoke-release.keystore   # → KEYSTORE_BASE64 secret
```

## CI

`.github/workflows/build.yml` runs on every push and manual dispatch: JDK 17 → Gradle wrapper
check → **unit tests** → **lint** → **debug APK artifact** (+ optional signed release). Both jobs
are green on the latest commit.

## Security summary

- `network_security_config.xml`: cleartext forbidden; system **and** user trust anchors.
- WebView: JS/DOM/cookies on, file access off, third-party cookies off, safe browsing on;
  `onReceivedSslError` always cancels; camera/mic/geolocation permission requests denied.
- Tokens: encrypted preferences only; never passed to JavaScript; `Authorization: Bearer` only on
  same-origin requests; Invoke's sliding renewal (`X-Refreshed-Token`) captured transparently.
- Permissions: `INTERNET`, `ACCESS_NETWORK_STATE`, `POST_NOTIFICATIONS`, foreground service
  (`dataSync`), `WAKE_LOCK` — nothing else. Camera capture goes through the OS camera app.

## Project layout

```
app/src/main/java/com/invoke/mobile/
  MainActivity.kt            — single activity, locale/RTL wrapping, overlays
  data/                      — profiles, encrypted store, OkHttp, probes, Socket.IO monitor, media repo
  service/                   — GenerationMonitorService (foreground dataSync)
  bridge/                    — JS bridge (blob: → native) + page scripts
  ui/components/             — the hardened full-screen WebView hosting the Invoke UI
.github/workflows/build.yml  — CI (tests, lint, APK artifacts, optional signed release)
```

## Honestly untested / limited

Verified by CI builds and by matching the Invoke 7.0.2 source (routes, payloads, events), but not
on physical hardware in this environment:

- Untested on real devices: install flow, Canvas gesture feel, camera capture from the chooser,
  biometric prompt flow, notification timing under Doze, MediaStore behavior on vendor skins.
- Untested against a live server: multiuser login + `X-Refreshed-Token` renewal, `media-cookie`
  thumbnail flow, video upload acceptance (server-side ffmpeg probe).
- Invoke-side limits, reported not faked: no standalone Gallery/Queue routes (see table); Arabic
  covers the app's screens only (the Invoke web UI is English-only); no push notifications without
  a server component; Android 8/9 saves via app storage + Share.
- The debug build has the `.debug` applicationId suffix and installs alongside a release build.
