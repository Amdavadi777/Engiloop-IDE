# Device testing (phase 3)

Spec section 25 asks for a documented test report from real hardware. EngiLoop has a built-in diagnostics screen
for this: in the workspace, tap the heart-monitor icon in the top bar.

## How to run a device test

1. Install the debug APK and finish setup (about 150 MB download).
2. Open the Agent panel and tap **Start engine**. The first start installs git and ripgrep into Ubuntu, which takes a
   few minutes once.
3. Open diagnostics, tap **Run checks**, then **Share report** and paste the Markdown into
   `docs/device-reports/<manufacturer>-<model>.md` (or send it in the project thread).
4. With a model connected, ask the agent to read a file, edit it, and run `git status`. Note whether each step worked.
5. Turn the screen off for 10 minutes with a task running, then check it finished.

## What a pass means

All checks PASS, the engine API answers, and step 4 and 5 work. Only then is a device listed as supported.

## Device matrix (spec 25)

| RAM | Device | Status |
|---|---|---|
| 4 GB | any | Should be blocked by the compatibility check |
| 6 GB | to find | Not tested |
| 8 GB | to find | Not tested |
| 8–12 GB | Samsung Galaxy Tab S9 (owner's) | Not tested |
| 12–16 GB | to find | Not tested |

Manufacturers to cover: Samsung, Xiaomi, OnePlus, Motorola, Google Pixel. Firebase Test Lab has physical ARM64 phones
for broader coverage without owning them.
