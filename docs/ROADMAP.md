# EngiLoop AI roadmap

Follows spec section 26. Each phase ends with: build, tests, fixes, verification on a device, docs updated.
No phase starts while the previous one has a critical issue open.

| Phase | Goal | Exit criteria | Status |
|---|---|---|---|
| 0–1 | Study OpenCode, license, architecture, Android constraints | `docs/PHASE0_FINDINGS.md`, foundation app compiles | **This PR** |
| 2 | Android ARM64 runtime proof of concept | Ubuntu 24.04 base + glibc engine pinned from official sources; first-run provisioning; proot launcher bundled | Code done, needs device run |
| 3 | Real OpenCode engine on physical hardware | Checklist in findings §8 passes on 6 GB and 8 GB devices; numbers recorded | Diagnostics tool done, device runs pending |
| 4 | Lightweight APK and runtime installer | Storage dashboard, cache cleanup, runtime update and removal (projects kept), free-space check before download | Code done, needs device run |
| 5 | Local project management | Create, open, import ZIP (zip-slip and size limits), clone over HTTPS, rename, archive, delete with confirmation; Room schema v1; lazy file tree. Accounts move to phase 12 with the backend | Code done |
| 6 | Three-panel IDE interface | Shared workspace state across rotation/folding; phone panes, tablet 3 panels, foldable 2-panel default; resizable and collapsible panels; top bar new session/terminal/overflow; Ctrl shortcuts; editor tabs | Code done, needs device check |
| 7 | Real OpenCode sessions and events | Event reducer (text, reasoning, tool calls, permissions, step files, errors); history reload; Ask/Plan/Build/Debug/Review via engine agents; approvals; cancel; undo with keep/restore; engine log tab | Code done, needs device run |
| 8 | Code editor | CodeMirror 6 in a locked-down WebView: highlighting for 25+ languages (Kotlin, Dart, Shell via legacy modes), search and replace, go to line, folding, bracket matching, undo/redo, tabs with unsaved markers, atomic UTF-8 saves that keep CRLF and BOM, autosave on tab switch and when the app goes to the background, side-by-side review of uncommitted changes from `/api/vcs/diff` | Done (PR #8). Startup and typing latency on a low-end phone still to be measured; fall back to Sora Editor if it is too slow |
| 9 | Model hub and providers | Live provider, model and integration lists from `/api/provider`, `/api/model`, `/api/integration`; search and filters (tool use, images, free, deprecated); connect with API key, OAuth (browser, callback on device, or pasted code), external and command methods using the engine's own forms; remove sign-ins; default model for new sessions and switching the open session (`/api/session/{id}/model`) | Done (PR #9). OAuth flows still need a check on a real device for each provider |
| 10 | MCP and plugins | Add, edit, remove, start and stop local (command) and remote (URL + headers) MCP servers; definitions persisted in the engine's global `opencode.json` (`mcp.servers`) and applied live via `/api/experimental/mcp/{server}`; live status from `/api/mcp` with OAuth sign-in for servers that need it; one-tap install of Node.js or Python in the userland for local servers; npm plugins added to `plugins` in config, status from `/api/plugin`, update check and update | Done (PR #10). Real MCP servers and plugins still to be exercised on a device |
| 11 | Terminal and Git | xterm.js terminal in a locked-down WebView attached to engine PTYs (`/api/pty`, WebSocket with the engine password), tabs, phone key row (Esc, Tab, sticky Ctrl/Alt, arrows, PgUp/PgDn), resize, reconnect, output kept across view rebuilds; Git panel: status, branches, recent commits from `/api/vcs*`, init, commit all, create/switch branch, pull (fast-forward only), push, commit identity, with git run as an argv list in the userland. Build, Output and Problems tabs say plainly what is not available | Done (PR #11). PTY support of the engine under proot still to be confirmed on a device |
| 12 | Subscriptions, accounts and backend | Self-hosted backend for your own VPS (`backend/server`, Node + PostgreSQL + Caddy, Docker Compose or systemd; replaced the first Supabase version): email-code sign-in, endpoints to verify Play subscriptions with Google (`subscriptionsv2`), bind each token to one account, acknowledge, process real-time notifications, delete accounts, serve app config. App: email-code sign-in, tokens encrypted with an Android Keystore key, Play Billing 8 with prices from Play, restore, manage link, account deletion, plan limits (Free/Pro/Ultra) on projects, MCP servers, terminals and plugins, 3-day offline grace. Builds without backend settings run on Free and say so | Done (PR #12). Needs the owner's VPS, domain, mail server, Play products, service account and Pub/Sub topic (see `backend/README.md`) |
| 13 | Security and performance hardening | Cleartext limited to 127.0.0.1 by network security config (without it the engine API would be blocked on API 28+); credentials excluded from device transfer; log and diagnostics redaction; safe mode (ask before shell, .env reads, outside-project files) written into engine permissions, on by default; sub-agent permission prompts always shown; Lite/Standard/Pro limits for editor file size, terminal history and count, chat history; Settings screen; StrictMode in debug; R8 rules for JS bridges; `docs/SECURITY.md` | Done (PR #13). Memory and battery profiling on real low-end phones still to do |
| 14 | Play Store release prep | targetSdk 36 (Play requirement from 31 Aug 2026), version 0.9.0, release signing from local.properties, notification permission request, About screen with open-source notices (GPL/LGPL source offer), privacy policy link, `docs/release/` checklist, store listing, data safety answers and privacy policy draft. Main open risk: Play policy on downloaded executable code | Prepared (PR #14). Upload, console setup and device testing are the owner's steps |

## Decisions taken in phase 0

* **Target OpenCode v2** (`@opencode/cli` 2.3.x), pinned in the runtime manifest.
* **Runtime: proot + Ubuntu 24.04 base + official glibc engine binary** (phase 2 replaced Alpine, see findings §9).
* **EngiLoop is a client of `opencode serve`.** No agent logic is re-implemented in Kotlin.
* **Stack:** Kotlin, Compose, Material 3, WorkManager, DataStore, OkHttp. Room is added in phase 5 when there is
  relational data. No DI framework until the app outgrows a small manual container.
* **minSdk 29 (Android 10), targetSdk 35, arm64-v8a only.**

## Open questions for the product owner

1. ~~Where to host runtime downloads?~~ Not needed: the engine comes from npm and Ubuntu from cdimage.ubuntu.com.
2. ~~Which physical devices are available?~~ Answered 2026-11-20: a Samsung Galaxy Tab S9 is available for testing, but the
   product must not be tuned for it. The target is the broad range of Android phones in the spec's tiers, so phase 3 still
   needs at least one 6 GB and one 8 GB phone from another manufacturer (borrowed devices or a cloud device farm such
   as Firebase Test Lab, which offers physical ARM64 phones).
3. App name and package id (`ai.engiloop.app` is a placeholder).
