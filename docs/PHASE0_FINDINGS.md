# Phase 0 findings: OpenCode on Android ARM64

Date: 2026-11-20. Source studied: `github.com/anomalyco/opencode` default branch `dev` (version 2.3.0 in
`package.json`), published binaries `@opencode/cli-linux-arm64` and `@opencode/cli-linux-arm64-musl` 2.3.2 from npm.

Everything below marked **verified** was checked by reading source or inspecting the published binaries. Nothing
has been executed on an Android device yet. That is phase 2 and needs physical hardware.

## 1. License

**Verified.** MIT License, "Copyright (c) 2025 opencode". EngiLoop may bundle, download, and redistribute the
engine commercially, as long as the copyright and license text ship with the app (add to an in-app "Open source
licenses" screen). The MIT license does not cover AI provider services, which have their own terms.

## 2. Architecture (what matters for EngiLoop)

**Verified.** Bun 1.4.4 + TypeScript monorepo built on Effect. Key packages:

| Package | Role |
|---|---|
| `packages/core` | The agent: sessions, agent loop, tools (read/edit/shell/grep/glob), permissions, providers and `models.dev` catalog, MCP client, plugins, PTY, worktrees, SQLite storage |
| `packages/server` | Effect `HttpApi` server exposing core over HTTP + Server-Sent Events |
| `packages/protocol` | API contract; `openapi.json` describes **143 paths** |
| `packages/client`, `packages/sdk` | TypeScript clients for that API |
| `packages/cli` | The `opencode` binary (`serve`, `run`, `mcp`, `plugin`, `auth`, `session`, `models` …) |
| `packages/tui`, `packages/app`, `packages/desktop` | Terminal UI, web UI (SolidJS), desktop shell. All are clients of the same server |

The important design fact: **the official TUI, web app and desktop app are all just clients of `opencode serve`.**
EngiLoop can be another first-class client without forking or rewriting the engine, which is exactly what the spec
asks for.

### Integration surface EngiLoop uses

* Start: `opencode serve --hostname 127.0.0.1 --port <p>`
* Auth: HTTP Basic, username `opencode`, password from `OPENCODE_PASSWORD` (`packages/server/src/auth.ts`,
  `packages/cli/src/env.ts`). EngiLoop generates a random password per launch and keeps it in memory only.
* Health: `GET /api/info` returns version, pid and capabilities.
* Events: `GET /api/event` (`text/event-stream`, one JSON object per `data:` frame, ~100 typed events such as
  `session.text.delta`, `session.tool.called`, `session.tool.success`, `permission.asked`, `session.revert.staged`,
  `mcp.status.changed`, `pty.created`).

### Spec features already provided by the engine API

| Spec section | Engine API |
|---|---|
| 7 Agent chat, streaming, cancel | `POST /api/session`, `/api/session/{id}/prompt`, `/interrupt`, `/message`, SSE deltas |
| 8 Approvals, checkpoints, undo | `/api/session/{id}/permission/{req}/reply`, `/revert/stage`, `/revert/commit`, `/diff`, `/fork` |
| 8 Modes (ask/plan/build) | `/api/agent`, `/api/session/{id}/agent` (agents are configurable in the engine) |
| 11–12 Model hub, providers, OAuth/keys | `/api/provider`, `/api/model`, `/api/model/default`, `/api/integration/*` (key, OAuth, external), `/api/credential/*` |
| 13 MCP | `/api/mcp`, `/api/experimental/mcp/{server}/connect`, `mcp.status.changed` events |
| 14 Plugins | `/api/plugin`, `/api/plugin/check`, `/api/plugin/update` |
| 16 Terminal | `/api/pty`, `/api/pty/{id}/connect` (WebSocket) |
| 10, 17 Files and Git | `/api/fs/list`, `/api/fs/read/*`, `/api/experimental/fs/write`, `/api/vcs/*`, `/api/worktree` |

So most of the product is "build a great Android client for these endpoints", not "build an agent".

### Version line

npm has two lines: `opencode-ai` **1.19.6** (v1 API) and `@opencode/cli` **2.3.2** (v2, what the `dev` branch builds,
`/api/*` routes). EngiLoop targets **v2**. The engine version is pinned in the runtime manifest and updated deliberately.

## 3. How the engine is distributed

**Verified** by inspecting the 2.3.2 binaries:

| | linux-arm64 (glibc) | linux-arm64-musl |
|---|---|---|
| Download (npm .tgz) | 120.5 MB | 119.9 MB |
| Binary on disk | 248 MB | 248 MB |
| Interpreter | `/lib/ld-linux-aarch64.so.1` | `/lib/ld-musl-aarch64.so.1` |
| Needed libs | libc, libdl, libm, libpthread | libc (musl), **libstdc++** |
| ELF segment alignment | 64 KB | 64 KB |

* It is a Bun single-file executable. Native modules are embedded and unpacked at runtime: `libopentui`, `libfff_c`
  (file search), `librust_pty_arm64(_musl)`, Parcel `watcher.node`.
* Ripgrep is used from `PATH` if present, otherwise downloaded at runtime with a pinned SHA-256
  (`packages/core/src/ripgrep/binary.ts`).
* The server can turn off the file watcher and `fff` (`ServerOptions.fs`) if those native modules misbehave.
* A Node 26 SEA build script exists (`packages/cli/script/build-node.ts`) but only targets glibc Linux, macOS and
  Windows. There is **no Android target** in either build.
* The 64 KB segment alignment means the ELF itself loads on 16 KB page devices (Android 15+ Pixels). Whether Bun's
  JavaScriptCore runtime behaves on 16 KB pages is **unknown** until tested.

## 4. Android constraints

1. **No Android build.** Android uses Bionic, not glibc or musl. Bun has no official Android target. The Linux
   binaries need their own C library and loader. We cannot assume they run directly (spec 3 is right).
2. **W^X since Android 10.** Apps targeting API 29+ may not `execve()` files they wrote to their data directory.
   Google Play requires target API 35, so the Termux trick of targeting API 28 is not available. Executable code
   must come from the APK's `nativeLibraryDir`, or be mapped by a loader that lives there.
3. **The engine spawns processes.** Shell tool calls, git and ripgrep are all `exec`s, so every child needs the same
   workaround, not just the first launch.
4. **Phantom process limit (Android 12+).** Android may kill child processes of an app beyond a system-wide limit
   (32 by default), and OEMs can be stricter. The engine plus shells plus MCP servers can hit this. Mitigation:
   foreground service, few concurrent processes in Lite mode, and documenting the developer option on Android 14+.
5. **Background limits.** A foreground service (type `specialUse`, which needs a Play Console declaration) keeps the
   process alive while an agent works. Downloads use WorkManager with a `dataSync` foreground notification.
6. **Storage.** Runtime lives in `noBackupFilesDir`, projects in `filesDir/projects`. App storage does not allow
   hard links, which some tools use (handled by `proot --link2symlink` and by copying in our extractor).

## 5. Runtime options compared

| Option | Works with Play target API 35? | Child processes | Effort | Verdict |
|---|---|---|---|---|
| A. Port Bun + engine to Bionic | Yes | Native | Very high, unsupported upstream | Not now |
| B. Ship glibc `ld.so` as `libld.so`, run the glibc binary through it | Yes for the engine | Breaks: every child exec needs the same trick | Medium | Not enough on its own |
| **C. proot (in `nativeLibraryDir`) + small Alpine userland + musl engine** | Yes: proot's loader maps binaries instead of exec'ing them | Works: proot intercepts every exec | Medium | **Recommended** |
| D. Run the engine on a server | Yes | n/a | Low | Violates spec 2/21 (local-first). Optional fallback only |

Option C details:

* APK ships `libproot.so`, `libproot-loader.so`, `libtalloc.so` (~1 MB total).
* First launch downloads a pinned Alpine aarch64 userland with `bash`, `git`, `ripgrep`, `libstdc++`
  (estimated 30–40 MB, to be built and hashed locally) and the official engine tarball (120 MB).
* Launch: `proot -r rootfs -b engine:/opt/opencode -b projects:/workspace … /opt/opencode/bin/opencode serve`
  (see `core/src/main/kotlin/ai/engiloop/core/engine/EngineLaunchSpec.kt`).
* Cost: proot uses `ptrace`, so syscall-heavy work (git on large repos, `npm install`) is slower than native. The
  model call dominates agent latency, so this is acceptable for a first version, but it must be measured.
* Licensing: proot is GPL-2.0 and talloc LGPL-3.0. They run as separate programs (no linking with EngiLoop code), so
  shipping them is fine, but the app must include their licenses and a source offer.

## 6. What this phase built

* `core` (pure Kotlin, 19 unit tests pass): compatibility tiers and modes from spec 4, runtime manifest with pinned
  SHA-256 and HTTPS-only validation, resumable-download planning, a safe streaming tar extractor (symlinks, long
  names, path-traversal protection), proot launch spec, SSE parser and engine event model. One test extracts the
  **real** OpenCode 2.3.2 ARM64 archive and checks its hash and size.
* `app` (Android, Compose, Material 3): first-launch device check from real system APIs, runtime installer on
  WorkManager (resume, pause, cancel, retry, SHA-256 before install, atomic swap), engine launcher that reports
  Running only after `GET /api/info` answers, a minimal real agent panel (creates a session, sends a prompt, shows
  streamed text and raw engine events), and the adaptive workspace shell.

## 7. Not verified yet (honest list)

* The engine has **not** been run on Android. In this cloud machine I could not execute the downloaded binary or
  reach Google's Android SDK servers, so the APK has to be compiled on a machine with the Android SDK (Android Studio), not here.
* The Alpine userland component is not built yet; its manifest entry has no hash, and the installer refuses it on
  purpose. Until it exists, setup stops with a clear message.
* `scripts/fetch-proot.sh` uses Termux's prebuilt proot and talloc. It is a proof-of-concept path and must be
  replaced by a reproducible NDK build before release.
* Bun on Android kernels under proot, 16 KB page devices, the phantom-process killer, and OEM battery managers
  (Xiaomi, Samsung, OnePlus) all need device testing.

## 8. Phase 2 proof-of-concept checklist (needs a physical ARM64 phone)

1. Build the Alpine userland image locally (`apk add bash git ripgrep libstdc++ ca-certificates`), publish it, pin its
   SHA-256 in `default-manifest.json`.
2. Install the debug APK, run setup, start the engine.
3. Pass: `GET /api/info` answers; a session is created; with a free model (for example OpenCode Zen or a BYOK key)
   the agent reads a file, edits it, and runs `git status` through its shell tool.
4. Record: cold start time, idle RAM, RAM during a task, storage used, behaviour after screen off for 10 minutes.
5. Repeat on a 6 GB device, an 8 GB device, and one 16 KB page device if available.

Only after this passes should phases 4 and later build on it (spec 28: runtime first, then the IDE).

## 9. Update for phase 2 (2026-11-20): Ubuntu instead of Alpine

Phase 2 switched the userland from Alpine to **Ubuntu 24.04 base (ARM64)**, the same choice as
[OpenCode Pocket](https://github.com/evilqin/opencode-pocket), an open-source app that runs OpenCode locally on
Android with Termux's proot and Ubuntu (distributed outside Google Play). The two "OpenCode" apps on Google Play are
remote clients that need a computer or server, so they are not a model for a local engine.

* Rootfs: `ubuntu-base-24.04.5-base-arm64.tar.gz` straight from `cdimage.ubuntu.com`, 29.9 MB download, 100.8 MB
  unpacked, SHA-256 from Ubuntu's `SHA256SUMS`. No self-hosting needed.
* Engine: the glibc build `@opencode/cli-linux-arm64` 2.3.2 (no `libstdc++` gap; Ubuntu ships glibc and libstdc++).
* First start runs a one-time provisioning step inside proot: writes `/etc/resolv.conf` from Android's current DNS
  servers, configures apt to work under proot's fake root, and installs `git`, `ripgrep`, `ca-certificates`,
  `openssh-client` with apt, which verifies Ubuntu's signatures. About 15–25 MB more download.
* Verified here: both archives match their pinned hashes and extract correctly with EngiLoop's own extractor
  (symlinks and hard links included). Running them still needs a device.
