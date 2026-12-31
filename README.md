# Invoke Mobile — Android app for self-hosted InvokeAI 7.0.2

A small, focused Android app (Kotlin + Jetpack Compose + Material 3) that opens your own
**InvokeAI 7.0.2** web interface in a hardened, full-screen WebView — with phone conveniences the
desktop UI can't give you: real server profiles (home IP + Tailscale) with automatic switching,
authenticated media downloads into `Pictures/Invoke` and `Movies/Invoke`, sharing into Invoke from
any app, and generation-finished notifications driven by Invoke's **real** Socket.IO event stream.

- HTTPS only. Plain HTTP is refused everywhere (network security config + runtime checks).
- SSL errors are never ignored. System **and** user-installed CAs (e.g. your Caddy root CA) are trusted.
- No keystores, passwords or tokens are committed. Sign-in tokens live in encrypted storage.

---

## 1. Get the APK (no Android knowledge needed)

1. Put this repository on GitHub (push it, or use the repo this branch is already on).
2. Open the repository → **Actions** tab → the **Build** workflow runs automatically on every push.
3. When it finishes (a few minutes), open the run → scroll to **Artifacts** → download
   **`invoke-mobile-debug-apk`**.
4. Unzip the artifact on your phone and open the `.apk` inside it.
5. Android will ask to allow installs from that app (Settings → install unknown apps → allow once).
   Install it. You can also hit **Run workflow** in the Actions tab to trigger a fresh build.

### Optional: signed release APK

The workflow also has a `release` job. If the following **GitHub Secrets** exist
(Settings → Secrets and variables → Actions), it builds a signed `invoke-mobile-release-apk`
artifact too; otherwise that job is skipped silently:

| Secret | Meaning |
| --- | --- |
| `KEYSTORE_BASE64` | Your release keystore, base64-encoded |
| `KEYSTORE_PASSWORD` | Keystore password |
| `KEY_ALIAS` | Key alias inside the keystore |
| `KEY_PASSWORD` | Key password |

To create a keystore (any machine with the JDK) and prepare the secret:

```bash
keytool -genkeypair -v -keystore invoke-release.keystore \
  -alias invoke -keyalg RSA -keysize 2048 -validity 10000
base64 -w 0 invoke-release.keystore   # this string goes into KEYSTORE_BASE64
```

The keystore file itself is **never** committed — it is decoded from the secret only inside the CI
runner (`*.keystore` is git-ignored).

---

## 2. Connect to your server

**First launch** shows the setup screen:

1. Enter your server address — **https only**, e.g. `https://192.168.1.10:9090` or your Tailscale
   address `https://mybox:8443`. Subpath deployments work too (`https://example.com/invoke`).
2. Tap **Test connection**. The app calls the real Invoke endpoint
   `GET /api/v1/auth/status` and reports the result (reachable / certificate problem / not Invoke).
3. Add a second profile (name it "Home" and "Tailscale", tick the Tailscale chip for the remote one).
4. Leave **Automatically switch to a reachable server** on: at launch and whenever connectivity
   changes, the app probes the current profile first; if it is unreachable it fails over to the
   first reachable profile (preferring Tailscale on mobile data).

Sign-in happens **inside the web UI itself** (Invoke's own login page), so tokens stay where Invoke
puts them; the app additionally stores refreshed tokens in Android encrypted storage
(`EncryptedSharedPreferences`) for its native API calls. Tokens are never exposed to web JavaScript.

### Caddy / private CA

If your server uses a Caddy root CA: install the CA certificate on the phone
(Settings → Security → More security settings → **Install a certificate** → CA certificate).
The app's network security config trusts **system + user CAs**, so the WebView, uploads and
downloads all validate. Errors are shown, never bypassed.

---

## 3. Using the app

- **Full-screen web UI** — JavaScript, DOM storage, cookies, WebSockets (Socket.IO), autoplay media
  all enabled, so every Invoke 7 feature works: Workbench, Canvas, Workflows, Gallery, video.
- **Shortcuts** — drawer (hamburger) has Generate, Canvas, Gallery, Workflows, Upscale, Video,
  Models, Queue, plus app Settings and Servers. Phone bottom bar: Generate, Canvas, Gallery,
  Upscale, Video. Shortcuts navigate **in-page** (hash routes, no reload), so nothing you had open
  is lost.
- **Back button** — walks back through web page history before it exits the app.
- **Reload / Full screen / zoom / desktop width / landscape** — in the top bar menu. Full screen
  hides all app chrome (a small exit button floats in the corner). Pinch-zoom of the page is off by
  default so the Invoke Canvas keeps its own pinch gestures; enable it in the menu if you want it.
- **Controls never cover Invoke's UI** — the top bar and bottom bar are part of the app layout
  (Invoke renders between them), and the drawer is opened only from the menu button; edge swipes
  are never intercepted, so Canvas panning/drawing works.
- **Offline / errors** — a clear screen with a Retry button appears when there is no network or the
  page fails to load; external links (different host) open in your normal browser.
- **Tablets / landscape** — wide screens keep the bottom bar out of the way and Invoke gets the
  full width; the drawer carries all shortcuts.

### Phone features

- **Upload from camera / gallery / files, several at once** — tap any file input in Invoke; the
  native chooser offers Files/Gallery plus Camera capture, with multi-select.
- **Share into Invoke** — in any app, share an image or video → **Invoke Mobile**; it uploads via
  the real `POST /api/v1/images/upload` / `POST /api/v1/videos/upload` and lands in your gallery.
  Sharing an https link opens it in the app when it belongs to your server.
- **Save media** — Invoke's own download buttons work; `blob:` URLs are fetched by the page itself
  and passed to the native bridge; `http(s)` media URLs are downloaded with your authentication.
  The menu item **Save media on page** batch-saves every gallery image/video currently rendered.
- **Where files go** — images: `Pictures/Invoke`, videos: `Movies/Invoke` (Android 10+). On
  Android 8/9 the app saves into its own storage and the **Share** chip lets you export/share them
  (no storage permission needed). A small chip appears after every save with a Share button.
- **Generation notifications** — the app keeps a **native Socket.IO** connection to Invoke's event
  stream (`ws/socket.io`, authenticated handshake, `subscribe_queue`), and notifies when a queue
  item completes or fails. The optional **background monitor** (Settings → Generation
  notifications → Background monitor) runs as a foreground service with a visible notification so
  events arrive while the app is closed.

### Android background limits (the honest explanation)

Android intentionally restricts background work: Doze, App Standby and battery saver can delay
network activity and notifications. This app does not fake push notifications — Invoke has no push
server. Instead it holds a **foreground service** (type `dataSync`, a visible notification) that
Android permits, plus a partial wake lock. Even so:

- Battery saver / adaptive battery may still delay events — exempt the app under
  Settings → Apps → Invoke Mobile → Battery → **Unrestricted** for the most reliable notifications.
- If Invoke itself is unreachable (server asleep, Tailscale down), no notification can arrive.
- With the background monitor **off**, you still get completion notifications while the app is open
  or in recents; the app also wakes/holds the screen during generations when "Keep screen on while
  generating" is enabled.

### Lock and language

- **Fingerprint lock** — Settings → Privacy → biometric lock. Uses the real system BiometricPrompt
  (falls back to your screen lock on Android 11+). The app re-locks whenever you leave it.
- **English + العربية** — the app's own screens translate and switch to RTL automatically
  (Settings → Language). The Invoke web UI itself has no Arabic translation — that is an Invoke
  limitation, not the app's.

---

## 4. Project layout (for the curious)

```
app/src/main/java/com/invoke/mobile/
  MainActivity.kt            — single activity, navigation state, locale/RTL wrapping
  InvokeApp.kt               — application class, notification channels
  data/                      — profiles, encrypted store, settings, OkHttp, probes,
                               Socket.IO queue monitor, media upload/download repository
  service/                   — GenerationMonitorService (foreground dataSync)
  notifications/             — notification channels and builders
  bridge/                    — JS bridge (blob: → native) + page scripts
  ui/                        — ViewModel, theme, i18n helper, screens (Setup/Home/Settings/Lock)
app/src/test/                — unit tests (URL validation, profile normalization)
.github/workflows/build.yml  — CI: unit tests, lint, debug APK artifact, optional signed release
```

Everything is pinned: Gradle 8.13, AGP 8.13.0, Kotlin 2.2.10, Compose BOM 2025.09.00 (Material 3),
JDK 17, compileSdk/targetSdk 36, minSdk 26.

## 5. What is honestly untested / limited

Tested by construction (Invoke 7.0.2 source-matched routes, payloads and events) and by CI builds,
but **not on a physical device** in this environment, so:

- Untested on real hardware: install flow, Canvas gesture feel, camera capture from the chooser,
  biometric prompt flow, notification timing under Doze, MediaStore behavior on vendor skins.
- Untested against a live Invoke server: multiuser login + token renewal (`X-Refreshed-Token`),
  `media-cookie` flow for gallery thumbnails, video upload acceptance rules (ffmpeg probe).
- **Invoke-side limitations, reported not faked:**
  - Invoke has no standalone routes for **Gallery** and **Queue**: Gallery opens the Launchpad
    (which shows recent outputs), Queue opens the Workbench where the queue panel lives.
  - Arabic exists only for the app's own screens; the Invoke web UI is English-only.
  - Push notifications require a server component Invoke doesn't have — hence the foreground
    monitor approach described above.
  - Android 8/9 devices save media app-privately + Share (no storage permission is requested).
- The debug build has the applicationId suffix `.debug` and can be installed alongside a release.

## 6. Security summary

- `network_security_config.xml`: cleartext forbidden; system + user trust anchors.
- WebView: JS/DOM/cookies on, file access off, third-party cookies off, safe browsing on;
  `onReceivedSslError` always cancels; camera/mic/geolocation permission requests are denied.
- Tokens: encrypted preferences only; never passed to JavaScript; `Authorization: Bearer` only on
  same-origin requests; sliding renewal via `X-Refreshed-Token` is captured transparently.
- Permissions: `INTERNET`, `ACCESS_NETWORK_STATE`, `POST_NOTIFICATIONS`, foreground service
  (`dataSync`), `WAKE_LOCK`. Nothing else. Camera use goes through the OS camera app via intents.
