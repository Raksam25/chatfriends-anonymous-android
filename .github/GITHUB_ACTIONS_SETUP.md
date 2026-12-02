# GitHub Actions Setup Guide

Converted from GitLab CI (`.gitlab-ci.yml`) to GitHub Actions workflows.

## Workflows Created

### 1. `.github/workflows/verify.yml`
Runs on every push and pull request to `main` or `develop`:
- **android-test-and-lint**: Unit tests + Android lint (required for release)
- **sql-tests**: SQL tests (RLS, privacy, rate limits) — runs if `supabase/` changed or on main
- **edge-functions**: Type-check and test Deno functions — runs if `supabase/functions/` changed or on main
- **secret-scan**: Gitleaks security scan on every commit

### 2. `.github/workflows/release.yml`
Runs **only** when you push a tag matching `v[0-9]+.[0-9]+.[0-9]+` (e.g., `v1.0.0`):
- Builds and signs the release AAB (`bundleRelease`)
- Validates all signing secrets and config before building
- Creates a GitHub Release with the signed AAB and mapping.txt (for crash de-obfuscation)
- **Optional**: Uploads to Google Play Store (commented out, see below)

### 3. `.github/workflows/pages.yml`
Runs on push to `main` when files in `web/` change, or on manual trigger:
- Builds privacy policy and delete-account pages with environment variables
- Deploys to GitHub Pages (accessible at `https://<owner>.github.io/<repo>`)
- Requires `DEVELOPER_NAME`, `CONTACT_EMAIL`, `EFFECTIVE_DATE` secrets

---

## GitHub Setup Steps

### Step 1: Enable GitHub Pages (optional, for web pages)

1. Go to **Settings > Pages**
2. Set **Source** to "GitHub Actions"
3. Leave everything else as default

The `pages.yml` workflow will automatically deploy on push to main.

---

### Step 2: Configure Secrets

Go to **Settings > Secrets and variables > Actions**.

#### Required for Release Builds

Add these **masked** secrets (and mark as **protected** if your repo is public):

| Secret | Value | Notes |
|--------|-------|-------|
| `RELEASE_KEYSTORE_B64` | Base64 of your upload keystore | `base64 -w0 upload.jks` |
| `RELEASE_STORE_PASSWORD` | Keystore password | From your upload key setup |
| `RELEASE_KEY_ALIAS` | Key alias | From your upload key setup (usually `upload`) |
| `RELEASE_KEY_PASSWORD` | Key password | From your upload key setup |
| `SUPABASE_URL` | Your Supabase project URL | `https://xxxxxxxxxxxx.supabase.co` |
| `SUPABASE_ANON_KEY` | Your Supabase anon key | From Supabase dashboard (safe to expose) |
| `MAP_TILE_URL` | MapLibre tile provider style URL | e.g., `https://...style.json` |
| `PRIVACY_POLICY_URL` | Published privacy policy URL | Must be real (not placeholder) |

#### Required for Web Pages Deployment

Add these secrets:

| Secret | Value |
|--------|-------|
| `DEVELOPER_NAME` | Your name/organization name |
| `CONTACT_EMAIL` | Email address for support/privacy inquiries |
| `EFFECTIVE_DATE` | Effective date of privacy policy (e.g., `2026-01-01`) |

#### Optional: Google Play Store Upload

To automatically upload to Play Store on release:

1. **Create a Google Play service account:**
   - Go to [Google Cloud Console](https://console.cloud.google.com)
   - Create a new project or use existing
   - Enable Google Play Developer API
   - Create a service account with **Editor** role for your Play app
   - Download the JSON key

2. **Add to GitHub Secrets:**
   - Secret name: `PLAY_STORE_SERVICE_ACCOUNT_JSON`
   - Value: Paste the entire JSON (it's safe; Google Play doesn't expose it)
   - Mark as **masked** and **protected**

3. **Enable in `release.yml`:**
   - Uncomment the "Upload to Play Store" step in `.github/workflows/release.yml`
   - Adjust the `track` value: `internal` → `alpha` → `beta` → `production`

---

## How to Create a Release

### 1. Bump Version
Edit `app/build.gradle.kts`:
```kotlin
versionCode = 2  // Always increment
versionName = "1.0.1"
```

Commit to `main`:
```bash
git add app/build.gradle.kts
git commit -m "Bump version to 1.0.1"
git push
```

### 2. Create Tag & Push
```bash
git tag v1.0.1
git push --tags
```

GitHub Actions will:
1. ✅ Run verify jobs (tests, lint, secrets scan)
2. ✅ Build the signed AAB (`bundleRelease`)
3. ✅ Create a GitHub Release with artifacts
4. ✅ *(Optional)* Upload to Play Store

### 3. Find Your Release
- Go to **Releases** tab on GitHub
- Download the signed `.aab` and `mapping.txt`
- Or if Play Store upload is enabled, it goes directly to Play Console

---

## Key Differences from GitLab CI

| Feature | GitLab CI | GitHub Actions |
|---------|-----------|----------------|
| **Trigger on tags** | `rules: - if: $CI_COMMIT_TAG =~ /...*/` | `on: push: tags: - 'v[0-9]+...` |
| **Conditional jobs** | `rules:` block | `if:` condition in job |
| **Path-based triggers** | `changes: ["path/**/*"]` | `paths: ["path/**/*"]` |
| **Cache** | `cache: key: files: [...]` | `gradle-build-action` (auto) or `actions/cache` |
| **Artifacts** | `artifacts:` auto-kept | `upload-artifact` action (auto cleanup after retention) |
| **Service containers** | `services: [...]` | `services: {...}` or use container-per-step |
| **Secrets** | `$CI_VARIABLE` | `${{ secrets.VARIABLE }}` |
| **Pages deployment** | `pages:` → GitLab Pages | GitHub Pages built-in with `deploy-pages` |
| **Environment vars** | `variables:` global | `env:` per-job/global + `${{ secrets.X }}` |

---

## Protected Tags (Optional Security)

For enhanced security on release builds, make version tags protected:

**Settings > Branch protection rules > Add rule:**
- Pattern: `v*`
- ✅ Require pull request reviews before merging (if applicable)
- ✅ Require status checks to pass
- ✅ Restrict who can push to matching branches

This ensures only certain people can push tags and trigger releases.

---

## Troubleshooting

### "RELEASE_KEYSTORE_B64 is not set"
Check that the secret is added in **Settings > Secrets and variables > Actions**.
Make sure it's not marked as "environment" (should be "Repository" scope).

### "Real SUPABASE_URL ... must be set for a release"
The placeholder values are only for verification builds.
Add real values in GitHub Secrets.

### "SQL tests failing"
The SQL tests job only runs if:
1. `supabase/` files changed, OR
2. Building on `main` branch

Ensure your Docker setup matches `supabase/tests/run.sh` expectations.

### Pages not deploying
1. Check **Settings > Pages** is set to "GitHub Actions"
2. Check that `DEVELOPER_NAME`, `CONTACT_EMAIL`, `EFFECTIVE_DATE` secrets are set
3. The page will be at `https://<owner>.github.io/<repo>/`

---

## Next Steps

1. ✅ Commit these workflow files to `.github/workflows/`
2. ✅ Add required secrets in GitHub Settings
3. ✅ Optional: Set up Play Store service account & enable upload
4. ✅ Test: Push a version tag (e.g., `v0.0.1-test`) and watch the workflow run
5. ✅ Delete `.gitlab-ci.yml` once confident GitHub Actions is working

---

## References

- [GitHub Actions Docs](https://docs.github.com/en/actions)
- [Android Gradle Build Action](https://github.com/gradle/gradle-build-action)
- [Google Play Upload Action](https://github.com/r0adkll/upload-google-play)
- [gitleaks GitHub Action](https://github.com/gitleaks/gitleaks-action)
