# Another Dimension — Android App (Kotlin)

Official lightweight **Kotlin** Android application for **[ANOTHER DIMENSION](https://anotherdimension.zya.me/)** — Tanym Barakah's personal universe of Bengali sci-fi thrillers, serial stories, and creative writings.

## Highlights
- **100% Pure Kotlin** (Zero Java sources) — R8 minified release APK (`~0.90 MB`).
- **Wide Android Compatibility:** Supports **Android 9.0 Pie (API 28)** through **Android 15+ (API 35)**.
- **Cosmic Dark Experience:** Custom adaptive vector launcher icon, deep-void splash overlay, and neon top progress indicator.
- **Native Bottom Navigation:** `Home` → `Blog` → `About` → `Contact` → `Share` (native Android Share Sheet for any story).
- **Persistent Reader Experience:** Full `localStorage` and cookie support preserving the site's Void/Nebula/Daylight visual modes, Bengali Reader HUD settings, scroll-resume position, and Saved Stories Vault.
- **Smart Navigation & Offline Mode:** Pull-to-refresh, external links opened cleanly in native apps/browser, double-tap back to exit, and a futuristic offline retry view.
- **Automatic GitHub Releases Updater (`v1.1.0+`):** Checks `github.com/tanymbarakah/another-dimension-android` on startup and prompts readers to download & install whenever a newer release is published (plus a *Check for Update* option inside the dropdown menu — zero extra navbar clutter).

## Download
Grab the latest verified signed APK from the **[Releases](../../releases)** tab.

## Local Release Build Setup
Sensitive signing files (`signing/keystore.jks`, `keystore.properties`, and `local.properties`) are excluded via `.gitignore`.

1. Copy `keystore.properties.example` to `keystore.properties` and add your keystore credentials (or export `AD_STORE_FILE`, `AD_STORE_PASSWORD`, `AD_KEY_ALIAS`, `AD_KEY_PASSWORD`).
2. Run:
   ```bash
   ./gradlew :app:assembleRelease
   ```
3. Signed APK output: `app/build/outputs/apk/release/app-release.apk`.

---
© 2027 Another Dimension by Tanym Barakah
