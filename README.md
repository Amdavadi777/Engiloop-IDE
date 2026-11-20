# EngiLoop AI

An Android IDE that runs the official, open-source [OpenCode](https://github.com/anomalyco/opencode) agent engine
locally on ARM64 phones and tablets.

**Status: all 14 phases written, not yet run on hardware.** The core module is unit tested. The Android app has
not been compiled or run on a device yet. See [docs/ROADMAP.md](docs/ROADMAP.md) for what each phase does and
what is still unverified, [docs/SECURITY.md](docs/SECURITY.md) for the security model, and
[docs/release/RELEASE_CHECKLIST.md](docs/release/RELEASE_CHECKLIST.md) for what remains before a Play release.

Features: an agent chat with Ask, Plan, Build, Debug and Review modes, permission prompts and undo; a CodeMirror
editor with change review; an xterm.js terminal on the engine's PTYs; Git; a model hub with API key and OAuth
sign-in; MCP servers and plugins; projects (create, import a ZIP, clone); a storage manager; device checks;
accounts and Play subscriptions; safe mode; and Lite, Standard and Pro performance modes.

## Layout

```
core/   Pure Kotlin: compatibility rules, runtime manifest, SHA-256, tar extraction,
        engine launch spec, OpenCode API models, SSE parser. Builds and tests on any JVM.
app/    Android app (Compose, Material 3): onboarding, runtime installer, engine
        controller, workspace (agent, editor, files, terminal, git), model hub,
        MCP/plugins, account and plan, settings.
editor-web/   Sources for the bundled CodeMirror and xterm.js pages (npm ci && npm run build).
backend/      Self-hosted server for your VPS: accounts, Play subscriptions (Node, PostgreSQL, Docker).
scripts/fetch-proot.sh   Puts the proot launcher into jniLibs (proof-of-concept path).
```

## Build

```
./gradlew :core:test                       # any machine with JDK 17+
./scripts/fetch-proot.sh                   # optional: needs patchelf, binutils
./gradlew :app:assembleDebug               # needs the Android SDK
./gradlew -Pengiloop.coreOnly :core:test   # machines without the Android SDK
(cd backend/server && npm ci && npm test)   # backend, Node 22.18+
```

Optional values in `local.properties`: `engiloop.backendUrl`, the HTTPS address of your backend (accounts and
subscriptions; without it the app runs on the Free plan), and the `engiloop.signing.*` keys for release signing.

Without the proot launcher the app still builds and runs, and its compatibility check reports that the engine
cannot start on this build.

## How the engine runs

1. The APK carries only the proot launcher (about 1 MB).
2. First launch checks the device, shows the exact download size, then downloads the official Ubuntu 24.04 base image
   (30 MB) and the official `@opencode/cli-linux-arm64` package (121 MB). Both are checked against pinned SHA-256 hashes before install.
3. On first start it installs `git` and `ripgrep` into Ubuntu with apt. Then the app starts `opencode serve` on `127.0.0.1` inside proot with a random per-launch password, waits for
   `GET /api/info`, and only then reports the engine as running.
4. The UI talks to the engine through its HTTP API and live event stream. The agent loop, tools, permissions,
   providers, MCP and plugins are all the engine's own.

## Third-party licenses

OpenCode is MIT licensed. proot (GPL-2.0) and talloc (LGPL-3.0) run as separate programs; their licenses and a
source offer must ship with any release build.
