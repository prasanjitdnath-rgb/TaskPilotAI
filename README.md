# TaskPilot AI

Smart Android auto-task performer: record gestures, replay them in loops, schedule by date/time,
generate macros from plain English (Claude API), and a self-learning loop that tunes step timing.

## Image click automation (Android 11+)
1. Open the recorder panel, press **●**, then **📷** on the screen that shows the target image.
2. Drag a box around the image → **Use image**. The step is added (and performed once so recording continues).
3. In **Macros → ✏️ Edit steps** open the image step to set **text to type after clicking**, match strictness,
   search timeout and *stop macro if not found*. You can also add *Type text* steps.
Matching is on-device (grayscale template search, no OpenCV). Screenshots use the accessibility API.

## Get an APK
This sandbox could not reach Google/Gradle servers, so the APK is built on GitHub:
1. `./push_to_github.sh MyRepo private`  (or the manual git commands it prints)
2. GitHub → **Actions → Build APK → TaskPilotAI-apk** artifact (a debug-signed, installable APK).
3. Tag `v1.0.0` (`git tag v1.0.0 && git push origin v1.0.0`) to get it on the **Releases** page.
Or locally: `./gradlew assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`.

## Build
1. Open this folder in Android Studio (Koala+). It will create the Gradle wrapper and sync.
2. Run on a device/emulator (API 26+).

## First-run setup (in-app prompts guide you)
- Enable **TaskPilot AI** in Settings → Accessibility (performs the taps/swipes).
- Allow **Display over other apps** (floating recorder).
- For exact scheduled runs: allow **Alarms & reminders**; exclude the app from battery optimization.
- AI Studio: paste your Anthropic API key (stored on-device only).

## Architecture
- `service/AutoAccessibilityService` — dispatches tap / long-press / swipe / text-click / back / home / open-app.
- `service/FloatingPanelService` — overlay recorder (● ■ ▶), captures touches then replays them through.
- `engine/MacroEngine` — loops, progress, run logging. `engine/Learner` — offline delay tuning.
- `engine/Scheduling` — AlarmManager exact alarms, reboot restore, once/daily/weekly.
- `engine/Ai` — natural-language → macro JSON. `ui/*` — Compose Material 3 dark UI.

## Notes
- Scheduled runs need the phone powered on; a secure lock screen (PIN/pattern) blocks gestures.
- Some apps (banking, DRM) block accessibility gestures by design.
