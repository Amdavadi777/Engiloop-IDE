# Play Store release checklist

Items marked **(you)** need the owner's accounts or decisions. Nothing here has been submitted.

## 1. Blockers to settle before the first upload

- [ ] **Policy on downloaded executable code (high risk).** Google Play's Device and Network Abuse policy says an app "may not download executable code (such as dex, JAR, .so files) from a source other than Google Play". EngiLoop downloads the Ubuntu base image and the OpenCode engine binary at first run and runs them through proot.
  - Apps with the same design are on Play today (OpenCode Pocket, UserLAnd and others), but approval is at Google's discretion.
  - **(you)** Decide how to proceed:
    - (a) submit as is and explain in the review notes that the downloads are a user-chosen Linux environment and a developer tool;
    - (b) ship the engine inside the app bundle using Play Asset Delivery, so it comes from Google Play (about 120 MB compressed, which needs install-time or fast-follow asset packs);
    - (c) distribute outside Play first (GitHub Releases or another store).
  - My recommendation is (b) for the engine, while keeping Ubuntu packages as user-initiated downloads. This is a code change I can make once you choose.
- [ ] **Foreground service declaration.** The engine uses `specialUse`. In Play Console → App content → Foreground service permissions, describe it as "Runs the user's local AI coding engine while a task is in progress" and attach a short screen recording.
- [ ] **Real-device testing.** Run the matrix in `docs/DEVICE_TESTING.md`: at least one 4 GB, one 6 GB and one 8 GB phone from different manufacturers, plus a tablet. The app has not run on hardware yet.
- [ ] **Build proot from source.** Replace the Termux prebuilt proot and talloc (`scripts/fetch-proot.sh`, proof of concept) with a reproducible NDK build. Publish the matching source to meet GPL-2.0 and LGPL-3.0, and record the version in `assets/third_party_notices.txt`.

## 2. Build
- [ ] **(you)** Create an upload key (`keytool -genkeypair -v -keystore upload.jks -keyalg RSA -keysize 4096 -validity 10000 -alias upload`). Keep it out of git; `.gitignore` already blocks `*.jks`.
- [ ] Add this to `local.properties`:
  ```
  engiloop.signing.storeFile=/absolute/path/upload.jks
  engiloop.signing.storePassword=…
  engiloop.signing.keyAlias=upload
  engiloop.signing.keyPassword=…
  engiloop.backendUrl=https://api.your-domain.com
  ```
- [ ] Run `./scripts/fetch-proot.sh` (or the NDK build), then `./gradlew :app:bundleRelease`.
- [ ] Install the release build on a device (`bundletool build-apks --connected-device …`). Check that R8 didn't break serialization, the editor and terminal bridges, or billing.
- [ ] Set `versionCode` and `versionName` in `app/build.gradle.kts` and raise them for every upload.
- [ ] Opt in to Play App Signing.

## 3. Play Console setup (you)
- [ ] Create the app. Package `ai.engiloop.app` is a placeholder; change `applicationId` and `namespace` first if you want a different one, because it can't be changed after the first upload.
- [ ] Store listing: use `STORE_LISTING.md`. You need a 512×512 icon, a 1024×500 feature graphic, and phone, 7-inch and 10-inch screenshots.
- [ ] Privacy policy: fill in `PRIVACY_POLICY.md` and host it. The easy way is to save it as HTML at `backend/server/public/privacy.html`; your backend then serves it at `https://api.your-domain.com/privacy`. Put that URL in the listing and in `privacy_policy_url` in `strings.xml`.
- [ ] Data safety form: use `DATA_SAFETY.md`.
- [ ] Account deletion: the in-app path is More → Account and plan → Delete account. The web URL is `https://api.your-domain.com/delete-account`, which your backend serves.
- [ ] Content rating questionnaire (it's a developer tool with no user-generated public content), target audience (18+ or 13+, not children), and the ads declaration (no ads).
- [ ] Subscriptions: `engiloop_pro` and `engiloop_ultra`, each with `monthly` and `yearly` base plans. Set prices per country (for example ₹199 and ₹399 a month).
- [ ] Monetization setup: Pub/Sub topic for real-time developer notifications (see `backend/README.md`).
- [ ] License testers for testing billing.
- [ ] Release tracks: internal testing, then closed testing. New personal developer accounts must run a closed test with at least 12 testers for 14 days before production.

## 4. Backend (you)
- [ ] Do every step in `backend/README.md`: VPS, domain, mail, `.env`, Docker Compose (or systemd), service account, Pub/Sub, backups.

## 5. Before promoting to production
- [ ] No open crash or ANR clusters in the pre-launch report.
- [ ] Billing tested end to end with license testers: buy, restore, upgrade Pro → Ultra, cancel, grace period, account hold.
- [ ] Device matrix results recorded in `docs/device-reports/`.
