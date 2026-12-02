# Releasing ChatFriends to Google Play

What this build is, how to ship it, and what is **not** done yet. Play policy changes often: treat the
policy links in Play Console as the source of truth and re-check each item before submitting.

## What the build guarantees (verified by building it)

| Item | State |
|---|---|
| `targetSdk` / `compileSdk` | 36 (Play's requirement for new apps and updates since 2026-08-31) |
| Artifact | Android App Bundle (`bundleRelease`), R8 minified + resource shrunk, native debug symbols included |
| Signing | From `RELEASE_*` variables only. Without them the bundle is **unsigned** (Play rejects it) and the build prints a warning |
| Blank-config guard | `assembleRelease`/`bundleRelease` fail if `SUPABASE_URL`, `SUPABASE_ANON_KEY`, `MAP_TILE_URL` or `PRIVACY_POLICY_URL` is empty |
| Merged permissions | `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_COARSE_LOCATION`, `ACCESS_WIFI_STATE` (added by MapLibre). **No** fine location, microphone or notifications |
| Network | HTTPS only (Network Security Config). Cleartext is allowed to `10.0.2.2`/`localhost` in **debug builds only** |
| Backup | Disabled, plus explicit data-extraction rules: the auth session and message cache never leave the device. Both are also encrypted at rest with a Keystore key |
| 16 KB pages | All 64-bit native libraries (arm64-v8a, x86_64) are 16 KB aligned |
| Tests | 39 JVM tests (JUnit + Robolectric Compose UI), 8 Deno tests, SQL privacy/RLS/moderation/age/deletion tests (`supabase/tests/run.sh`) |

## One-time setup

1. **Play Console:** developer account verified; create the app; enable **Play App Signing**.
2. **Upload key** (Google holds the real signing key; this is only your upload key):
   ```
   keytool -genkeypair -v -keystore upload.jks -alias upload -keyalg RSA -keysize 4096 -validity 9125
   ```
   Keep `upload.jks` out of the repo and back it up. If it is lost you must ask Google to reset it.
3. **Local signing:** put the four `RELEASE_*` values in `local.properties` (see `local.properties.example`).
4. **CI signing:** set the variables listed at the top of `.gitlab-ci.yml` (masked + protected).
   `RELEASE_KEYSTORE_B64` is `base64 -w0 upload.jks`.
5. **Backend:** apply all migrations in `supabase/migrations/` in order, create the buckets
   (`avatars`, `chat-media`, private `report-evidence`), deploy the Edge Functions. See `supabase/README.md`
   for the deploy order and the retention job (`pg_cron`).

## Public web pages (privacy policy + delete-account)

`web/` holds both pages as plain HTML with `{{DEVELOPER_NAME}}`, `{{CONTACT_EMAIL}}`, `{{EFFECTIVE_DATE}}`
placeholders. `web/build.sh <dir>` fills them from environment variables and **fails if any is unset**.
The `pages` CI job runs it on the default branch and publishes with GitLab Pages; set the three variables
in CI/CD settings. Any static host works too: run the script and upload the output.

1. Set `DEVELOPER_NAME`, `CONTACT_EMAIL` (a mailbox someone actually reads), `EFFECTIVE_DATE` in CI.
2. Merge; open the published `privacy.html`; set `PRIVACY_POLICY_URL` to that URL (CI variable and `local.properties`).
3. Enter the same URL as the privacy policy, and `.../delete-account.html` as the delete-account URL, in Play Console.

**Have these texts reviewed** (ideally by whoever handles legal/privacy): they describe the code's behaviour
but also make commitments you must be able to keep: deletion by email "within 30 days", reports and evidence
"kept as long as needed" (set an actual retention period), and no analytics/crash reporting (re-edit if you enable Crashlytics).

## Shipping a version

1. Edit `versionCode` (must increase every upload) and `versionName` in `app/build.gradle.kts`.
2. Merge to the default branch with CI green, then `git tag v1.0.1 && git push --tags`.
3. CI builds the signed `.aab` and keeps `mapping.txt` (needed to read de-obfuscated crash traces).
   Locally: `./gradlew bundleRelease`.
4. Upload to **Internal testing** first, then Closed, then Production with a **staged rollout** (start at 1-10%
   and watch Android vitals before widening). Play cannot roll back a bundle: ship a higher `versionCode`.

Personal developer accounts created after Nov 2023 must run a closed test (about 12 testers for 14 days)
before applying for production. Confirm the current numbers in Play Console.

## Play Console declarations (draft: verify each against reality)

**Data safety.** Derived from what the code collects; you are responsible for its accuracy, including
anything your backend vendors do.

| Data | Collected | Why | Shared with third parties | Optional |
|---|---|---|---|---|
| Email address | Yes | Account | No | No |
| Date of birth, gender (profile) | Yes | 18+ age gate, profile (ID documents are **not** collected) | No | DOB required, gender optional |
| Name (display name), bio, city/country | Yes | Profile | No (other users see them only after a mutual connection) | Partly |
| Approximate location | Yes | Nearby discovery | No (others see a coarse distance band only) | Yes, can be denied |
| Photos (profile) | Yes | Profile | No | Yes |
| Messages | Yes | Chat | No | n/a |
| User IDs | Yes | Account | No | n/a |

- Encrypted in transit: **yes** (TLS enforced). Data is **not** end-to-end encrypted (the server moderates and
  attaches evidence to reports): do not claim E2E.
- Deletion: in-app account deletion exists, and `web/delete-account.html` is the public page Play requires
  (steps in the app, or an email request for people who cannot sign in). Publish it (see *Public web pages*
  below) and enter its URL in *App content, Data safety, Delete account URL*.
- Crash/diagnostics: Firebase Crashlytics is **off** (commented out in `app/build.gradle.kts`). If you enable it,
  update the form (crash logs, diagnostics, device identifiers) and the privacy policy first.
- Retention: reports and their pseudonymous ids are kept after account deletion on purpose (see `supabase/README.md`).
  Say so in the privacy policy.

**Other declarations:** privacy policy URL (public; `web/privacy.html`, linked in-app from the sign-in and Profile screens);
target audience **18+ only**; content rating questionnaire (stranger chat, user-generated content, approximate
location sharing); no ads (declare "no" unless added); no financial/health features.

**User-generated content policy.** Required: in-app report and block (**done**: chat, profile and connections
screens; blocked-users list), a way to act on reports (**tooling done**, staffing is yours), and an age restriction (self-declared DOB, see below).

## Not done yet: be honest in review

Items found by the review and **not** fixed in Phases 1-3:

- **Report moderation: tooling built, process not.** Migration 0010, the `moderation` function and
  `tools/moderation.html` let named moderators review, decide and audit reports. You still need to name the
  people, agree a response time (e.g. check the queue daily, act on threats within hours), and write the
  appeal path. No warnings, appeals or reporter feedback yet.
- **Age verification: scaffold only.** The 18+ gate for everyone is a self-declared date of birth. The
  backend for provider-based verification exists (migration 0011, `start-age-verification`,
  `age-verification-webhook`) but **no vendor is wired in**, so the Dating intent is hidden
  (`DATING_ENABLED=false`). Pick a vendor, add its adapter, then enable Dating. See `supabase/README.md`.
- **Encryption at rest: done, but only unit-tested.** The auth session and the cached message text are
  encrypted with AES-256-GCM using a non-exportable Android Keystore key (`data/local/secure/`). The cipher
  logic has JVM tests; the Keystore itself has never run on a real device or emulator here. Test sign-in,
  app restart, and an app update on real devices. If the key is lost the user is just signed out. Other
  local data: sender/chat ids, timestamps and the onboarding flag are not encrypted. The Room cache uses
  destructive migration on purpose (it is disposable, re-fetched from the server).
- **Chat text is still readable by us**: this protects the device, not the server (not end-to-end encrypted).
- **Chat media is not available.** The voice and attach buttons are removed, and the database refuses
  non-text messages from clients (migration 0012). Before adding it back you need: a picker/recorder,
  `chat-media` storage policies (none exist yet), size/type limits, and a moderation plan for images between
  strangers. Audio would also need `RECORD_AUDIO` and a Data safety update.
- **Push notifications** are not implemented (`POST_NOTIFICATIONS` intentionally not declared).
- **UI tests run on the JVM only; no real-device testing has been done.** `ui/ScreenTests.kt` composes the
  real sign-in, blocked-users, delete-account (password) and chat screens with Robolectric (SDK 34) and checks
  text, format arguments, enabled states and actions. There is no emulator here (no KVM), so nothing has run
  on a device. Robolectric also is not a real GPU/OEM: layout, IME, permissions, Keystore, maps and the
  release (R8) build still need physical devices (low-end, a recent Pixel, a tablet/foldable, Android 8 through
  16) before production. Robolectric downloads its Android jars from Maven Central on first run (CI needs network).
- **No certificate pinning** (deliberate: Supabase-managed certificates rotate).
- **Localisation: ready, not translated.** All screen text and user-facing messages now come from
  `res/values/strings.xml` (154 strings; text produced outside Compose goes through `core/ui/UiStrings`).
  Only English exists. Still English-only by design because they are *values stored on the server*, not
  display text: interest names, report reasons, and language names (`OnboardingViewModel`,
  `SafetyDialogs`, `ProfileViewModel`); to localise them, add a display-label mapping that keeps the stored
  key. Also not localised: intent/gender chip labels (derived from enum names), "m"/"km" distance units,
  and the date format. The privacy and delete-account web pages are English only too. Add `values-xx/`
  folders to translate (have a native speaker review: legal text and safety wording especially).
- Toolchain is AGP 8.13 / compileSdk 36. Play is expected to require API 37 around Aug 2027, which means the
  AGP 9 migration: see *Upgrading to API 37 / AGP 9* below. It is deliberately **not** done before launch.

## Upgrading to API 37 / AGP 9 (do after launch, before the Play deadline)

**When.** Not needed to launch: the app targets API 36, which Play accepts today. The deadline is expected
around **31 Aug 2027** (Play moves the required target level up by one each year). That date is from Play's
yearly pattern and has **not** been confirmed: check *Play Console, Policy and programs, App content / target
API level* for the current one. Plan to start by **March 2027**, which leaves slack. Play usually offers a
one-time extension of a few months, but do not rely on it. Do it after the first release has a real-device
baseline, so a regression can be told apart from an old bug.

**Why it is a project, not a version bump.** The versions in `gradle/libs.versions.toml` are pinned to the
newest set that works together on AGP 8.13. These move only as a group:

| Held back today | Needs |
|---|---|
| Newest AndroidX (Compose 1.13, Lifecycle 2.11, core 1.19...) | compileSdk 37 and AGP 9.1 |
| Hilt 2.59+ | AGP 9 |
| supabase-kt 3.7+ and kotlinx-serialization 1.12+ | Kotlin 2.4 (which also breaks Hilt 2.58's metadata reader) |
| `resolutionStrategy` pin on the Lifecycle group (`app/build.gradle.kts`) | remove once Lifecycle can move |

**Checklist**

1. [ ] Confirm the current Play deadline and the exact required `targetSdk`. Note the date here.
2. [ ] Branch. Record the baseline first: `./gradlew testDebugUnitTest lintRelease bundleRelease` passes, bundle
       size and `mapping.txt` kept, SQL and Deno tests green. Keep the last release `.aab` and its mapping file.
3. [ ] Read the *Android 17 / API 37 behaviour changes* and the AGP 9 release notes. List anything that touches
       this app: location permissions, edge-to-edge and insets, back handling (predictive back is already on),
       foreground/background limits, network and Keystore behaviour, `R8` defaults.
4. [ ] Upgrade in this order, building and testing after **each** step (do not batch):
       a. Gradle wrapper (update `distributionSha256Sum` from the official checksum, regenerate `gradle-wrapper.jar`);
       b. AGP 9.x and the Android Studio version it needs (update the README/`docs` mention of Narwhal 3);
       c. Kotlin 2.4 and the matching KSP;
       d. Hilt 2.59+ (and `hilt-navigation-compose`);
       e. supabase-kt 3.7+, Ktor and kotlinx-serialization 1.12+;
       f. Compose BOM, AndroidX libraries, Room;
       g. `compileSdk` and `targetSdk` to 37, then remove the Lifecycle `resolutionStrategy` pin.
5. [ ] Fix the AGP 9 breaking changes (built-in Kotlin, new DSL interfaces, removed/renamed properties). Re-check
       what this project customises: `signingConfigs.release`, the `verifyReleaseConfig` task and its wiring to
       `assembleRelease`/`bundleRelease`, `buildConfigField` values, `unitTests.isIncludeAndroidResources`, lint
       settings, `ndk.debugSymbolLevel`, and the project-level `kotlin { compilerOptions }` block.
6. [ ] supabase-kt moved several minor versions: re-test sign-in/sign-up, session refresh, Realtime
       (`messages:<chatId>` channels and `decodeRecord`), Storage, Functions (`invokeJson`), and the custom
       `EncryptedSessionManager` (its `SessionManager` interface may have changed).
7. [ ] Verify the release build, not just debug:
       - R8: no `missing_rules.txt`; DTO serializers still kept; `mapping.txt` produced.
       - Merged release manifest still declares only `INTERNET`, `ACCESS_NETWORK_STATE`,
         `ACCESS_COARSE_LOCATION`, `ACCESS_WIFI_STATE`: MapLibre and other libraries have re-added permissions
         before (fine location did), and new library versions can do it again.
       - 64-bit native libraries still 16 KB aligned.
       - Bundle size not unexpectedly larger.
8. [ ] Re-run every automated check: unit and Robolectric UI tests, lint (0 errors), the SQL suite, the Deno
       tests. Update the CI image (`ANDROID_IMAGE`, JDK) if the new AGP needs it, and check the GitLab pipeline runs.
9. [ ] Test on **physical devices** (low-end, a recent Pixel, a tablet/foldable, Android 8 through 17):
       sign-up, onboarding, discover (location prompt, map), chat, block, report, delete account, sign-out,
       app restart with a stored session, and an **update over the previous release** (the encrypted session
       must survive it).
10. [ ] Update the docs that mention versions: `README.md` toolchain note, the table at the top of this file,
        and this section. Bump `versionCode`/`versionName`.
11. [ ] Ship as a normal release: Internal testing, then Closed, then a staged rollout, watching Android vitals.
        Keep the previous bundle and mapping file in case you need to ship a fix quickly.

**Rollback.** Play cannot roll a bundle back; ship a higher `versionCode` built from the last good branch.
If the upgrade stalls, stay on API 36 until the deadline and keep shipping security fixes on the current stack.

## Pre-launch checklist

- [ ] CI green on the release tag (tests, lint, SQL tests, secret scan)
- [ ] Release `.aab` signed by the upload key; Play accepts the upload
- [ ] Pre-launch report in Play Console reviewed (crashes, accessibility, security)
- [ ] Data safety, content rating, target audience, privacy policy URL, delete-account URL completed
- [ ] Release tested on physical devices; sign-up, onboarding, discovery, chat, block, report, **delete account** exercised
- [ ] Staged rollout started small; Android vitals watched (aim: user-perceived crash rate < 1.09%, ANR < 0.47%)
- [ ] Moderators added to `moderators`, console tested against the real project, a named person owns the queue and the security contact
