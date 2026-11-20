# Data safety form: suggested answers

These are based on what the code does. Please check them against your final backend setup.

**Does the app collect or share user data?** Yes, it collects some. It shares none with third parties for their own use.

| Data type | Collected | Shared | Purpose | Optional | Notes |
|---|---|---|---|---|---|
| Email address | Yes | No | Account management | Yes. Signing in is needed only for subscriptions | Stored in your backend database |
| User IDs | Yes | No | Account management | Yes | Random account id |
| Purchase history | Yes | No | App functionality (entitlements) | Yes | Play purchase token, product and expiry |
| App interactions, crash logs, diagnostics | No | No | — | — | No analytics or crash SDK. The diagnostics report is shared only when the user taps Share, and it is redacted |
| Files and docs (source code) | No | No | — | — | Projects stay on the device |
| Messages (prompts) | No | No | — | — | Prompts go from the device directly to the provider the user picked. EngiLoop's servers never see them |

**Is data encrypted in transit?** Yes. The backend uses HTTPS only.

**Can users request deletion?** Yes, in the app (Account and plan → Delete account) and at the web URL you provide.

**Note on AI providers:** when the user connects a provider, prompts and code context are sent to that provider under the user's own account and that provider's terms. Say so in the privacy policy. Under Play's definitions this is not EngiLoop "sharing", because it is user-initiated and goes to a service the user chose, but disclosing it is the safe choice.
