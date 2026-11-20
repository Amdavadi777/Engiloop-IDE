# EngiLoop backend

This is a small Supabase project. It handles only accounts, subscription verification, entitlements and app configuration (spec 21). Coding requests and project source code never pass through it; the AI engine runs on the phone.

| Piece | What it does |
|---|---|
| `supabase/migrations/…_init.sql` | Creates the `entitlements`, `purchases` and `app_config` tables. Row-level security is on: users can read only their own entitlement, and purchases can't be read from the app at all. |
| `functions/verify-purchase` | The app sends a Play purchase token here. The function checks it with Google's Play Developer API (`subscriptionsv2`), ties it to the caller's account (a token can unlock only one account), acknowledges it, and returns the entitlement. |
| `functions/entitlement` | Returns the caller's current entitlement. |
| `functions/rtdn` | Receives Play real-time developer notifications for renewals, cancellations, holds and refunds, and re-reads the subscription from Google. |
| `functions/delete-account` | Deletes the caller's account and its rows. Google Play requires in-app account deletion. |
| `functions/app-config` | Public, read-only app settings, such as the minimum version and notices. |

## What you (the owner) need to set up

None of these can be done from the code. Each needs your accounts.

1. **Create a Supabase project.** Note its URL and its anon key.
2. **Turn on email sign-in.** Go to Auth → Providers → Email, keep "Email OTP" on, and change the email template so it shows the `{{ .Token }}` code. The app signs in with a 6-digit code; there are no links to tap.
3. **Create the Play Console products.** These are subscriptions with the ids `engiloop_pro` and `engiloop_ultra`. Give each one two base plans, `monthly` and `yearly`, and set the prices there (for example ₹199 and ₹399 a month). The app shows the prices Google returns; nothing is hard-coded.
4. **Set up the service account.**
   - Create it in Google Cloud.
   - In Play Console → Users and permissions, invite its email and grant "View financial data" and "Manage orders and subscriptions".
   - Download its JSON key.
5. **Set up real-time developer notifications.**
   - Create a Pub/Sub topic and grant `google-play-developer-notifications@system.gserviceaccount.com` the Publisher role on it.
   - Set that topic in Play Console → Monetization setup.
   - Create a **push** subscription to `https://<project>.supabase.co/functions/v1/rtdn?secret=<RTDN_SECRET>`.
6. **Set the secrets and deploy:**

   ```sh
   supabase link --project-ref <ref>
   supabase db push
   supabase secrets set ANDROID_PACKAGE_NAME=ai.engiloop.app \
     GOOGLE_SERVICE_ACCOUNT_JSON="$(cat service-account.json)" \
     RTDN_SECRET="$(openssl rand -hex 24)"
   supabase functions deploy verify-purchase entitlement rtdn delete-account app-config
   ```

7. **Point the app at the backend.** Put this in `local.properties`, which is never committed:

   ```
   engiloop.backendUrl=https://<ref>.supabase.co
   engiloop.backendAnonKey=<anon key>
   ```

   A build without these values shows "Subscriptions are not set up in this build" and runs on the Free plan.

8. **Add a web page for account deletion.** Play's data-safety form also needs a deletion link that works outside the app. A simple form that emails you is enough to start with.

## Tests

```sh
node --test backend/supabase/functions/_shared/entitlement.test.ts   # Node 22.18+
```

These cover how Play subscription states map to entitlements: active, grace period, canceled until expiry, on hold, expired, the highest tier winning, and unknown products. The functions themselves type-check with `tsc` against a Deno shim. They have not been run against a live Supabase project or the Play API.
