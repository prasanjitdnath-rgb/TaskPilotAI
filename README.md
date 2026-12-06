# TaskPilot

Android auto-task performer: record gestures, replay them in loops, find & click images, type text,
schedule by date/time, and let on-device learning tune step timing. No cloud, no third-party AI, no internet permission.

## How it works
1. **Record** (home screen) → a floating window opens. Press ● , do your task once, press **Save**.
2. The saved macro opens in the **floating player**: pick the repeat count (− / + / quick chips / ∞) and press **Run**.
   The window shrinks to a bubble while running so it never blocks taps; tap the bubble to see progress or Stop.
3. **Previous macros**: tap ▶ on a macro card (or **Floating list**) to open it in the floating player.
   **Delete** is the trash icon on every card, and also inside the floating player/list.
4. **Image step**: while recording press **Image step**, drag a box around the picture (Android 11+).
   Edit steps → set text to type after the click, match strictness, timeout, stop-on-fail.
5. **Schedule** tab: run once / daily / weekly. **Insights** tab: on-device routine & reliability suggestions.

## Editing a macro (Macros → Edit steps)
- **Rename** from the card or at the top of the editor.
- **Add steps:** Tap, Long press, Swipe, Search image, Click text, Type text, Wait, Back, Home.
- **Coordinates:** type X/Y, or press **Pick on screen** and drag a crosshair over the real screen.
- **Search image** looks on the *whole screen* (no coordinates). Match % is adjustable (50–100, default 75; 60–80 works for most screens).
- **Smart verification** (per step, on by default): right app on screen before tapping, the area around the tap still
  looks as recorded, image matches must hold for a second, text must be visible/enabled, typed text is read back.
- **Clean duplicates** removes accidental double taps from older recordings.

## Setup on the phone
- First launch opens **Setup & permissions** (also on the home screen) and checks every permission live.
- Optional one-time elevated access: `adb shell pm grant com.taskpilot.ai android.permission.WRITE_SECURE_SETTINGS`
  → the app can enable its own accessibility service and re-enable it before scheduled runs.
- Settings → Accessibility → enable TaskPilot. (Sideloaded app? App info → ⋮ → **Allow restricted settings** first.)
- Allow **Display over other apps**. For exact schedules allow **Alarms & reminders**, exempt from battery optimisation.

## Get an APK
`./push_to_github.sh MyRepo private` → GitHub **Actions → Build APK → TaskPilotAI-apk** artifact.
Tag `v1.0.0` for a Releases download. Locally: `./gradlew assembleDebug`.
