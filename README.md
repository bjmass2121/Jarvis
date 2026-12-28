# Jarvis

## Latest upgrade

The repository now includes the extracted Android source in `project/`, with:

- Iron Man-style operational HUD status labels
- Voice personality profiles: Professional, Calm, and Witty
- Personality-aware AI prompts
- Voice speed and pitch changes through the Setup screen
- Optional on-device speech recognition preference

The build workflow uses `project/` first and keeps ZIP fallback support for older releases.

Common local requests (device toggles, volume/brightness, media/navigation, app open/close, basic status, small talk, arithmetic, unit conversions, and saved voice routines) take a priority offline route before screen-analysis and AI routing. Basic arithmetic and supported unit conversions are also answered locally in AI Chat when no files are attached. In Setup, users can save up to eight named routines with up to five allowlisted local actions each, then say `run routine <name>`. Calls, messages, payments, and arbitrary code are not accepted as routine steps. Setup also shows on-device local-vs-AI routing counts for voice/device commands; AI Chat usage is not included, and command text is never uploaded for these counts. The app records the local route time in its status line. This reduces avoidable work, but does not guarantee a 500 ms completion time: Android actions, speech recognition, network/AI responses, and third-party apps have variable latency. Device actions remain limited to the user's Android phone, granted permissions, and supported APIs.

When enabled in Setup, command recognition prefers Android's on-device recognizer when available. Hindi offline recognition depends on an installed Android speech model; disable the preference if the device's offline recognizer does not support the selected language.

Smart Device Automations are created and deleted in Setup. Each rule can run up to five allowlisted local actions on phone boot, charging, unplugging, low battery, or daily at a selected time. Say `run automation <name>` to test one or `list automations` to see saved rules. Android may delay daily triggers when exact-alarm access is unavailable.

Personal Command Shortcuts map a custom name to one allowlisted local action. Create/delete them in Setup, then say `run shortcut <name>` or `list shortcuts`.

Proactive Device Health is available with `device health`; it reports battery/charging, free storage, and network locally. With the guardian enabled in Setup, Jarvis can show a startup warning at 15% battery or 10% free storage.

Local Notification Digest requires Notification access enabled from Setup. It keeps at most 25 recent notifications temporarily in device memory. Say `notification summary`, `notification summary last hour`, `notifications from WhatsApp`, or `search notifications for <word>`; say `clear notification history` to erase that temporary list. These commands do not send notification text to AI.

The Notification privacy filter in Setup can restrict retention to selected launcher apps. Enable “Only retain selected apps” and choose apps; notifications from all other apps are discarded before local storage and keyword scans. An empty selection while filtering is on means no app notifications are retained.

Common app launch/close, single swipe/scroll, settings-page opening, and supported device toggles are routed directly to local Android actions before AI or screen-agent fallbacks. Try `open WhatsApp`, `WhatsApp band karo`, `swipe left`, `scroll down`, `open Wi-Fi settings`, or `Wi-Fi on`. Accessibility hand animation no longer blocks taps/gestures; Android launch animations, speech recognition, device policies, and settings transitions still have OS-controlled latency, so sub-500 ms completion cannot be guaranteed for every action.

The local action timeline retains up to 60 recent command/result entries on-device. Ask `aaj kya kiya?` or `pichla action kya tha?`, or open Setup > Local action timeline to inspect and clear it. Sensitive communication, memory, clipboard, and credential-style commands are recorded with their details hidden.

The local-first usage section now stores only the latest 100 local command-processing durations (no command text), with average and p95 values. Ask `speed report` or open Setup > Local-first usage. This measures Jarvis command handling after recognition, not speech-recognition time or Android's follow-on animation.