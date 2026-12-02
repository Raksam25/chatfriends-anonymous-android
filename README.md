# ChatFriends — Android V1

Location-based social discovery + dating. *Meet locally. Connect naturally.*

Built per the product PRD (`Chat_friends_app.odt`): Kotlin + Jetpack Compose + MVVM + Hilt,
backed by Supabase (Postgres + PostGIS + Auth + Realtime + Edge Functions), Cloudflare R2
for media, and Firebase for push/crash. Bluetooth/offline mode is a V2 milestone and is **not**
in this build.

## What's in V1 (the 12 MVP items)

Registration & login · nickname/profile · interests & intentions · nearby discovery ·
random 1:1 matching · temporary chat · connection request + mutual acceptance ·
profile reveal after acceptance · permanent connections · message history · block & report ·
privacy & location controls.

## Architecture

```
app/ (single module)
  core/        DI (Hilt), navigation (5 tabs), theme, shared UI
  domain/      plain-Kotlin models + enums (the shared contract)
  data/
    remote/    Supabase DTOs
    local/     Room message cache + DataStore
    repository/ interfaces (Repositories.kt) + Supabase-backed impls
  feature/     auth · onboarding · discover · randomchat · chat · connections · profile · safety
supabase/
  migrations/  0001 schema (PostGIS) · 0002 RLS · 0003 RPCs
  functions/   random-match · accept-connection · submit-report
```

**Security model:** Supabase **Row Level Security** is the core protection. A stranger's real
profile is unreadable until a mutual `connections` row exists; discovery goes only through
`SECURITY DEFINER` RPCs that return approximate distance bands and generated aliases — never raw
coordinates, phone, or email. Messages are encrypted in transit + at rest (not E2E) so the backend
can moderate and attach evidence to reports (per PRD §18.1).

## Setup

1. **Open in Android Studio** (Narwhal 3 / 2025.1.3 or newer, which AGP 8.13 requires). On first open it provisions the Android SDK and
   syncs the project (the Gradle wrapper is already committed).
2. **Secrets:** copy `local.properties.example` → `local.properties` and fill in `SUPABASE_URL`,
   `SUPABASE_ANON_KEY`, and `MAP_TILE_URL` (a MapLibre tile-provider style URL — not bare OSM tiles), and `PRIVACY_POLICY_URL` (https page; required for release builds, see `docs/RELEASE.md`).
3. **Supabase:** create a project, enable PostGIS, run the migrations in `supabase/migrations/` in
   order, create Storage buckets `avatars` and `chat-media`, and deploy the edge functions. See
   `supabase/README.md`.
4. **Firebase (optional for first run):** add `app/google-services.json`, then uncomment the
   `google-services` / `crashlytics` plugin lines in `app/build.gradle.kts` and the Firebase
   dependencies, plus the FCM service in the manifest.

## Build, install, and test on a real device

The Gradle wrapper (jar included, distribution checksum pinned) is committed, so `./gradlew` works
on a fresh clone. You need JDK 17+ (JDK 21 recommended) and the Android SDK with platform 36
(Android Studio installs both).

1. **Enable USB debugging** on the device: Settings > About phone > tap *Build number* 7 times to
   unlock Developer options, then Settings > Developer options > enable *USB debugging*.
2. **Connect the device** via USB (or Wi-Fi debugging) and authorize the RSA key prompt on the
   phone. Verify it's visible:
   ```
   adb devices
   ```
3. **Build a debug APK:**
   ```
   ./gradlew assembleDebug
   ```
   APK output: `app/build/outputs/apk/debug/app-debug.apk`.
4. **Install and launch on the connected device:**
   ```
   ./gradlew installDebug
   adb shell am start -n ai.trevolution.chatfriends/.MainActivity
   ```
   (Or run/debug directly from Android Studio with the device selected as the target.)
5. **Run unit tests** (JVM, no device needed):
   ```
   ./gradlew test
   ```
6. **Run instrumented tests on the connected device:**
   ```
   ./gradlew connectedAndroidTest
   ```
   No test sources exist yet (`app/src/test`, `app/src/androidTest` are empty) — these tasks will
   currently report "no tests found." Add JVM unit tests under `app/src/test` and
   instrumented/Compose UI tests under `app/src/androidTest` as coverage is built out.

## Trust & safety / compliance workstream (from PRD §18 — do before public launch)

- Age verification beyond self-reported DOB, gating the **Dating** intent: backend scaffold done, no vendor wired in, Dating hidden until one is (`supabase/README.md`, migration 0011).
- Google Play stranger-meetup/dating policy: in-app reporting done; moderation tooling built (migration 0010), staffing and response times are yours.
- India DPDP Act 2023: explicit consent, retention/deletion, hosting-region choice.
- Content moderation (image/text screening) budgeted as recurring cost, not optional.

## Out of scope for V1

Bluetooth/Nearby offline mode & mesh, group chats, audio/video calls, iOS, subscription billing.

## Quality gates, CI and releasing

```
./gradlew testDebugUnitTest lintRelease      # unit tests + Android lint (what CI runs on every MR)
./supabase/tests/run.sh                      # RLS / privacy / deletion SQL tests (needs Docker)
```

`.gitlab-ci.yml` runs both plus a secret scan on every merge request, and builds a signed release
bundle on `vX.Y.Z` tags. **Shipping to Google Play: see [docs/RELEASE.md](docs/RELEASE.md)** for the
signing setup, version bumps, the Data safety answers derived from this code, and the pre-launch
checklist.

Toolchain note (the upgrade plan is in `docs/RELEASE.md`, "Upgrading to API 37 / AGP 9"): the project is on AGP 8.13 / compileSdk 36 / Kotlin 2.3 on purpose. The newest
AndroidX, Hilt (2.59+) and supabase-kt (3.7+) releases need AGP 9 / compileSdk 37 or Kotlin 2.4.
Moving up is a deliberate migration, not a version bump. `app/build.gradle.kts` pins Lifecycle for
that reason.
