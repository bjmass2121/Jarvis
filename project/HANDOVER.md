# Jarvis - Handover (source v162)

Android app (Kotlin, package `com.bhupendra.jarvis`). Personal voice assistant for Vivo T1 4G, Android 14. Hindi/Hinglish/English.

## How a command flows
1. `Listeners.kt` wake word "Jarvis" (or Continue mode) -> `JarvisService.beginCommand()` starts listening; this cancels any older command (`Brain.abortGen`, session id, `Cancel.bump()`, `AutoMode.stop()`).
2. `JarvisService.onCommand()` -> `Brain.handle()`.
3. `Brain.handle()` tries, in order: special local routes (app search, share screenshot, clipboard-to-WhatsApp, WhatsApp parse) -> `Instant.handle()` (no AI, no internet) -> Gemini with tools.
4. Every stage checks `abortGen`; a newer command stops older actions and drops their reply.
5. Result text is spoken by `Speaker.kt` and shown in the home chat box.

## Rules the owner insists on
- Say "done" only after the result is real. Never claim success without proof.
- Local phone actions must not use AI. Use AI only for open-ended or internet requests.
- Ambiguous request: ask, do not guess.
- Contacts: exact full name wins. One spoken first name with exactly one matching contact calls that contact. Several matches: list the names and ask. Words like "me", "mujhe" are never contact names ("call me" = my own number).
- "Phone" depends on context: phone setting, phone model, or a call.
- A new command or "Jarvis" must stop the previous command before it acts.
- Never delete old ZIPs. Repo build workflow is `build.yml`.

## Module map
- **JarvisService.kt**: Foreground service: wake word, command listening, Bluetooth earbuds mic routing, session control (a new command or "Jarvis" cancels the old one).
- **Listeners.kt**: Offline "Jarvis" wake word (Vosk), CommandEar speech recognition, Speller.
- **Instant.kt**: Local commands with no AI/internet (volume, apps, call, settings, media, clipboard, search, WhatsApp parsing). Returns null when AI is needed.
- **Brain.kt**: Command router. Order: local shortcuts, Instant, then Gemini with tools. Tool list, system prompt, streaming, model fallback. Checks abortGen so interrupted commands do not run.
- **Device.kt**: Everything the phone physically does: calls, contacts lookup, SMS, WhatsApp, clipboard, apps, settings, volume, media, recording.
- **JarvisAccessibility.kt**: Accessibility service: read screen, tap, swipe, scroll, type, keys, close apps, skip ads.
- **Assist2.kt**: Notification read-out with privacy rules, OTP, accept/reject, screen questions, text copy, video watching.
- **Assist3.kt**: Call-history questions, learned aliases/words, suspicious-notification warnings.
- **AssistContext.kt**: Instant phone-state snapshot used to pick the meaning of ambiguous words.
- **AppKnowledge.kt**: Per-app learned controls kept on the phone.
- **AppControl.kt**: Jarvis knows and drives its own panels.
- **AutoMode.kt**: Hands-free auto scroll/swipe modes.
- **ActionLog.kt**: Remembers commands and results for context.
- **Phonetic.kt**: Sound-based matching of Hindi/English names and app names.
- **ForeignText.kt**: Converts other-language speech to Hinglish.
- **NluAI.kt / IntentAI.kt**: AI-based meaning extraction for settings and project intent.
- **Models.kt**: Gemini model discovery/ranking and the Cancel token object.
- **KeyPool.kt / Providers.kt**: Multiple API keys, free AI providers, key health and fallback.
- **Speaker.kt / Duck.kt / SpokenTime.kt**: Spoken replies (earbud-aware), audio ducking while listening, Hindi time speech.
- **Reminders.kt**: Reminders and scheduled commands, no AI needed.
- **Notes.kt**: In-memory notification store for read-out and reply.
- **UserModel.kt**: Shared on-phone memory of the user (language, style, remembered facts).
- **AiChat.kt / AiChatPanel.kt / ChatPdf.kt / MathText.kt / GeminiFiles.kt / OfficeText.kt**: AI Chat panel: saved chats, attachments, Office/PDF reading, chat PDF export, large media upload.
- **CoderPanel.kt / CodeRunner.kt / Builder.kt / BuilderService.kt / SafeDelete.kt**: Coder: projects, GitHub connection, build agent, local/remote runner, safe file deletion.
- **Game.kt / HandOverlay.kt**: Vision-based game agent and pointing-hand overlay.
- **Backup.kt / Updater.kt**: Encrypted backup to Downloads/Jarvis; self-updater from GitHub releases.
- **MainActivity.kt / SetupActivity.kt / ModeSheetActivity.kt / AssistActivity.kt / Extras.kt**: Home screen, Setup, mode sheet, assistant gesture entry, quick-settings tile, boot receiver.
- **CameraShotActivity.kt / RecordActivity.kt / RecordState.kt**: Photo and audio/video recording.
- **Ui.kt / Widgets.kt / ReactorView.kt / HudBackground.kt**: UI components and visuals.
- **JarvisApp.kt / ModeCatalog.kt / SelfInfo.kt / ImageFix.kt**: Prefs and event bus, mode list, Jarvis self-description, image cleanup.

## AI tools (49)
- `open_app`: Phone ka koi bhi installed app kholo.
- `list_apps`: Phone mein installed sabhi apps ke naam.
- `web_search`: Google par kuch search karke results kholo.
- `open_url`: Browser mein website ya link kholo.
- `play_youtube`: YouTube par video/gaana search karke chalao.
- `play_music`: Music app (Spotify/YT Music/JioSaavn) mein gaana chalao.
- `media_control`: Chal rahe music/video ko control karo.
- `set_volume`: Volume badlo. Ya to percent do ya action.
- `set_brightness`: Screen brightness set karo. -1 = auto brightness.
- `torch`: Flashlight/torch on ya off.
- `do_not_disturb`: Do Not Disturb mode on/off.
- `ringer_mode`: Phone ko silent, vibrate ya normal karo.
- `open_settings`: Koi settings page kholo. WiFi/Bluetooth/mobile data on-off ke liye page kholo, phir read_screen aur click_text
- `set_alarm`: Naya alarm lagao (24 ghante ka samay). Roz/roj/daily/saaton din ke liye daily=true. Existing alarm change karn
- `set_timer`: Timer shuru karo.
- `device_status`: Abhi ka samay, tareekh, battery, network aur phone ki jaankari.
- `call`: Kisi contact ya number ko phone call karo.
- `send_sms`: SMS bhejo.
- `share_image`: Abhi ka screenshot (ya latest photo) lekar kisi bhi app mein IMAGE ke roop mein bhejo/share karo. app khali ho
- `send_whatsapp`: WhatsApp par sirf TEXT message bhejo (screenshot ya photo nahi).
- `navigate`: Google Maps mein kisi jagah ka raasta shuru karo.
- `open_camera`: Camera kholo.
- `look_screen`: Screen ki tasveer AI se dekhkar saari cheezein batao: text, icons (unka matlab), buttons, input boxes, toggles
- `tap_icon`: Screen par kisi icon/button/cheez ko uske description se AI se dhundhkar tap karo, jaise 'search icon', 'upar
- `dial_in_app`: Kisi app (Truecaller, Phone...) ke dial pad mein number key-by-key dabao aur screen par dikhne se verify karo.
- `tap_visible_text`: Screen par dikhne wale text par tap karo (screenshot OCR se). Tab use karo jab read_screen/click_text se item
- `read_screen`: Abhi screen par kya dikh raha hai (texts, buttons) padho. Kisi app ke andar kaam karne se pehle ye use karo.
- `click_text`: Screen par diye gaye text ya label wale button/item par tap karo.
- `click_index`: read_screen ki list ka number dekar us item par tap karo (jab naam se click_text na chale, ya icon ho).
- `tap_position`: Screen par percent position par tap karo (jab text na ho).
- `scroll`: Content ko is disha mein dekhne ke liye scroll karo: down=neeche ka content, up=upar ka content.
- `swipe`: Finger ko is disha mein swipe karo: up=finger upar (next reel/page), down=finger neeche, left=finger baayein,
- `long_press_text`: Screen par diye text/label wale item ko long press karo.
- `edit_text`: Focused text box mein copy, paste, cut ya select_all karo.
- `type_text`: Focused ya pehle input box mein text likho.
- `press_key`: System button dabao.
- `wait`: Kuch second ruko (app load hone ke liye).
- `force_stop_app`: Sirf jab user force stop bole: app ko pura force stop karo.
- `set_toggle`: Phone ki setting on/off karo (wifi, bluetooth, hotspot, data saver, mobile data, airplane, location, nfc, batt
- `record`: Audio ya video recording shuru karo, ya chalti recording roko. App kholkar button dabane ki jagah yahi use kar
- `end_call`: Chalti call kaatna/hang up karna.
- `answer_call`: Aati hui call uthana.
- `copy_text`: Diya hua text clipboard mein copy karo.
- `briefing`: Abhi ka samay, tareekh aur phone ka status batao.
- `close_app`: App band karo (normal close). name na do to abhi khula app band hoga.
- `close_all_apps`: Recent apps sab band karo.
- `generate_image`: AI se nayi image banao aur gallery mein save karo.
- `remember`: User ke baare mein koi baat hamesha ke liye yaad rakho.
- `forget`: Yaad ki hui baat bhool jao.

## Build
- Gradle: `gradle assembleRelease -PverCode=<n>`; JDK 17; release signing uses secret `KS_PASS`.
- ZIP root is the project root (`app/`, `build.gradle.kts`, `settings.gradle.kts`). The owner's CI extracts it into `proj/`.
- Gemini keys are entered in Setup on the phone, not stored in the ZIP.

## Continuing the work (for the next AI)
Read in this order: this file, CODE_INDEX.md, then `Brain.handle`, `Instant.handle`, `Device.call/lookupNumber/whatsapp`, `JarvisService.beginCommand/onCommand`.

### How to change things safely
- Change the smallest area. Do not rewrite working modules. Keep all existing features.
- Add new phone commands to `Instant.kt` (local, no AI) before relying on AI tools in `Brain.kt`.
- Every new tool needs: declaration in the `tools` list in Brain.kt, a branch in `Brain.exec`, and the actual function in Device.kt.
- Long actions must check `Brain.abortGen` (captured at start) and stop when it changes.
- Report success only after verifying the result on screen/state. Otherwise say it did not work.
- Kotlin/Gradle must compile. Check duplicate function names, missing imports, overrides and types before delivering. Ask the owner for the exact Gradle error log when a build fails.

### Open work (not finished)
- Reported by owner as still failing: call handling (exact failing command and reply not yet captured).
- Non-local commands go through Gemini and can take 30-60 seconds; more commands should be handled locally in Instant.kt.
- Per-action screen verification before saying "done" is only partly implemented.
- App-specific flows (search box, profile, bio) and the exact letter-gap speech spelling are not finished.
- Nothing here has been verified on the Vivo T1 unless the owner says so; a green CI build only proves it compiles.

### Owner and style
Owner: Bhupendra (called Big Boss), Hindi/Hinglish, wants fast, practical work, large complete ZIPs, no regressions, no false claims. Old ZIPs must not be deleted. CI workflow in the owner's repo is `build.yml`; the ZIP's `.github/workflows/release.yml` may differ from it.
