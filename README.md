# Jarvis

## Latest upgrade

The repository now includes the extracted Android source in `project/`, with:

- Iron Man-style operational HUD status labels
- Voice personality profiles: Professional, Calm, and Witty
- Personality-aware AI prompts
- Voice speed and pitch changes through the Setup screen
- Optional on-device speech recognition preference

The build workflow uses `project/` first and keeps ZIP fallback support for older releases.

Common local requests (device toggles, volume/brightness, media/navigation, app open/close, basic status, small talk, and simple arithmetic) take a priority offline route before screen-analysis and AI routing. The app records the local route time in its status line. This reduces avoidable work, but does not guarantee a 500 ms completion time: Android actions, speech recognition, network/AI responses, and third-party apps have variable latency. Device actions remain limited to the user's Android phone, granted permissions, and supported APIs.

When enabled in Setup, command recognition prefers Android's on-device recognizer when available. Hindi offline recognition depends on an installed Android speech model; disable the preference if the device's offline recognizer does not support the selected language.