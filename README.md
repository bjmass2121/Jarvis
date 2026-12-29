# J.A.R.V.I.S. for Android

Jarvis is an Android voice assistant with hands-free wake-up, AI chat, local phone controls, accessibility-based screen interaction, and an AI coding workspace. This guide describes the source currently in `project/`; older ZIP archives may contain a different feature set.

## What Jarvis can do

### Voice assistant and local commands

- Start listening by tapping the reactor, using the optional Quick Settings tile, or saying **“Jarvis”** after enabling the offline wake-word model.
- Use voice or typed commands in English, Hindi, or Hinglish. Android provides command speech recognition and text-to-speech; installed language services and device settings affect availability.
- Common device commands are handled locally before AI routing, so supported actions do not need an AI request or internet connection. Examples: open or close apps, control volume and brightness, use the flashlight, set supported toggles, open settings pages, control media, check basic device status, and start built-in Night, Focus, Movie, or Normal modes.
- Set alarms and timers, and schedule reminders or supported commands for a later time.

### AI Chat and research

- Keep separate chat histories and choose a chat model. Setup supports Google Gemini, Groq, OpenRouter, SambaNova, NVIDIA NIM, Cloudflare Workers AI, and custom OpenAI-compatible services.
- Attach supported files and images to questions. Depending on the selected provider/model, Jarvis can analyze image input and use web search for research or up-to-date questions.
- Turn AI Chat Search Mode on to search the web for every question, or leave it off for questions that need current information.
- Generate images, save useful facts to Jarvis memory, and ask Jarvis to forget saved facts.
- Ask Jarvis to inspect the current screen or perform a screen task. AI-powered screen analysis requires Accessibility access and an available AI connection.

### Phone, media, and screen actions

With the needed Android permissions and supported apps, Jarvis can:

- Find, open, close, or force-stop apps; list installed apps.
- Adjust volume, brightness, ringer, Do Not Disturb, flashlight, and supported device toggles; open relevant Android settings pages.
- Search the web, open URLs, find and play YouTube or music-app content, control current playback, and start Google Maps navigation.
- Set alarms and timers; read basic time, date, battery, network, and device status.
- Place or end calls, answer calls where Android allows it, send SMS or WhatsApp text, share an image, and use an app dial pad. Calls and messages require the corresponding permissions and user-configured apps.
- Open the camera, start audio/video recording, and stop an active recording where supported.
- Read screen text and accessibility labels; tap visible text, icons, indexes, or coordinates; scroll, swipe, long-press, type, edit text, and send system keys.
- Run a game or other screen task through the AI screen agent. This needs Accessibility, network access, and an AI model; third-party apps and Android can limit what it can do.

The AI action catalog currently contains these tools:

- **Apps:** `open_app`, `list_apps`, `close_app`, `close_all_apps`, `force_stop_app`
- **Web and media:** `web_search`, `open_url`, `play_youtube`, `play_music`, `media_control`, `navigate`
- **Device and settings:** `set_volume`, `set_brightness`, `torch`, `do_not_disturb`, `ringer_mode`, `open_settings`, `set_toggle`, `device_status`, `briefing`, `set_alarm`, `set_timer`
- **Calls and sharing:** `call`, `send_sms`, `send_whatsapp`, `dial_in_app`, `answer_call`, `end_call`, `share_image`
- **Screen and text:** `look_screen`, `read_screen`, `click_text`, `click_index`, `tap_position`, `tap_icon`, `tap_visible_text`, `scroll`, `swipe`, `long_press_text`, `edit_text`, `type_text`, `press_key`, `wait`
- **Camera and assistant:** `open_camera`, `record`, `copy_text`, `generate_image`, `remember`, `forget`

Tool execution depends on permissions, Android version, network, the selected AI provider, and the target app. Many common device actions also have direct local command routes.

### Auto modes

Open **Setup > Mode list** to see each mode’s status, explanation, and commands.

| Mode | What it does |
|---|---|
| Auto Scroll / Auto Swipe | Repeats a chosen scroll or swipe direction at a selected interval while remaining in the app where it started. |
| Auto Reel / Video / Shorts | Waits for a reel to finish before advancing. Without an accessible progress bar, it checks for explicit replay/end labels and for the video frame to stop changing after playback has visibly moved. A per-reel timer remains the fallback when the screen exposes no reliable end signal. Sponsored/ad reels are skipped when detected. |
| Ad Auto-Skip | Taps a visible “Skip ad” control and skips detected sponsored reels. |
| Strict Mode | Restricts AI-initiated screen actions; supported direct commands remain available. |
| Continue Mode | Keeps listening for commands that include “Jarvis” until turned off. |
| Fast Wake | Starts command listening faster after the wake word, with a higher chance of false wake-ups. |
| Hand Icon | Shows a hand indicator for accessibility taps and swipes. |
| Search Mode (AI Chat) | Controls whether AI Chat searches the web for every question or only when useful. |
| Game / Screen Task | Uses AI and screen captures to work through a game or on-screen task until stopped. |

Auto modes are subject to Android accessibility behavior and app-specific layouts. They do not guarantee a fixed completion time or perfect end detection for every video.

### Notifications and personal assistance

- With Notification access enabled, Jarvis temporarily keeps up to 25 recent notifications in device memory. It can read recent notifications, announce a requested notification, and reply through an available notification action.
- Notification text is not sent to AI by the notification digest feature. Android may remove notifications or omit reply actions.
- Jarvis can warn about some suspicious notification patterns, report recent call history when Call Log permission is granted, and learn user-defined word aliases.
- The notification cache is temporary and is cleared by Android when the service or app data is removed; Jarvis does not provide an app-selection privacy filter in this source version.

### Coder and project workspace

The **Coder** panel creates and manages projects from plain-language requests. It supports code editing, project history, running supported programs, previewing web projects, and building APKs for supported Android projects. Jarvis can attempt to diagnose and repair build errors. Project jobs may continue after the screen closes; use the project controls to inspect or stop them.

Projects can include websites, web apps, Android apps, games, widgets, live wallpapers, and automation apps. Build outputs and available actions depend on the generated project and Android/build environment; AI-generated code should be reviewed before use.

### Backup and updates

- Jarvis can export and restore its app data using a backup file. Keep a backup somewhere safe before reinstalling or changing devices.
- The app checks the GitHub Releases update feed and offers the APK published there. Android may require approval to install updates from Jarvis.
- GitHub Actions uses `project/` as the build source when present and falls back to the newest repository ZIP for older layouts. Builds on branches other than `main` upload an Actions artifact; builds on `main` publish `jarvis.apk` and `version.json` to a GitHub Release.

## Getting started

1. Install the APK and open Jarvis.
2. In Setup, add an AI provider key if you want AI chat, web research, image generation, screen analysis, or Coder features. Local commands do not require a key.
3. Grant only the Android permissions needed for the features you plan to use. Enable **Jarvis Control** in Accessibility settings for screen actions.
4. Download the one-time wake-word model in Setup if you want the offline “Jarvis” wake word, then enable always-listening.
5. To keep background listening reliable, follow Setup’s battery-optimization and device-vendor background/autostart guidance.

## Permissions and privacy

Jarvis requests permissions for relevant features, including microphone, contacts/calls, SMS, images, notifications, Accessibility, overlays, system settings, and alarm scheduling. Android may show prompts or prevent an action even after permission is granted. Do Not Disturb and some device controls need separate Android settings access.

Local command routing stays on the phone. AI requests, attached files/images, web queries, or screen context that you ask an AI feature to analyze may be sent to the configured AI provider. Review that provider’s terms and privacy policy. Notification digests are retained temporarily on-device and are not automatically included in AI prompts.

## Build from source

The source is in `project/`. The GitHub Actions workflow uses Java 17 and Gradle 8.9, restores the release keystore from repository secrets, and builds the release APK. A local Android SDK and the project’s configured signing values are needed for a signed release build. Do not commit API keys, signing passwords, or keystore files.

## Release notes

- **v290:** Improved Auto Reel boundary detection and recovery. Progress is trusted only while it advances; stale progress falls back to per-reel detection/timing, failed swipes can retry, and frame comparison avoids unnecessary bitmap allocations.
- **Source update after v290:** Added replay/end-label and sustained-frame-stability detection for reels whose apps do not expose an accessible progress bar. This source change is not part of the v290 release.
- **Build workflow:** Builds from `project/` first while retaining ZIP fallback. Main-branch releases publish the updater’s APK and version metadata.

## Historical feature note

Some earlier source snapshots and README drafts described named voice routines, smart device automations, personal shortcuts, health guardian/route-stat dashboards, voice personality controls, and a notification app privacy filter. Those are not present in the current `project/` source and are therefore not listed as current capabilities. Older ZIP releases can differ.
