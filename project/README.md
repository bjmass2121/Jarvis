# JARVIS - Poori Guide (is file mein sab kuch)

## 1. Jarvis kya hai
Android phone ke andar chalne wala voice assistant. "Jarvis" bolne par sunta hai, Gemini AI se samajhta hai (jab zarurat ho), aur phone ko khud chalata hai. Package: `com.bhupendra.jarvis`.

## 2. Kaise kaam karta hai (flow)
1. Wake word "Jarvis" (Vosk, offline) ya reactor dabane par mic on hota hai.
2. Aapki awaz text banti hai (Google speech, offline ko preference).
3. **Instant.kt** pehle check karta hai: agar command seedhi hai (app kholna, settings, torch...) to turant phone par chala deta hai - Gemini aur internet ke bina.
4. Warna **Brain.kt** Gemini ko bhejta hai. Jawab stream hota hai aur pehla vakya aate hi bolna shuru ho jata hai. Gemini zarurat par tools (neeche list) chalata hai.
5. Gemini fail ho (503/429/limit) to agle model par apne-aap chala jata hai.

## 3. Bina internet / AI ke chalne wali commands (Instant)
- App kholna: "open yt music", "whatsapp kholo", "यूट्यूब खोलो"
- Settings pages: wifi, bluetooth, hotspot, airplane, mobile data, location, display, battery, nfc, storage, language, date, accessibility
- Torch on/off, Do Not Disturb, silent/vibrate/normal
- Volume (number, up, down, mute, max), Brightness (number, up, down, auto, full)
- Music: next, previous, pause, play
- Time, date, battery
- Accessibility se: screenshot, home, back, recents, lock, notifications, quick settings
- "Rahul ko call karo", "navigate to Jaipur", "X gaana chalao", "youtube par X chalao"
- Website: "open google.com"

## 4. AI wale tools (Gemini chalata hai) - 31
- `open_app` - Phone ka koi bhi installed app kholo.
- `list_apps` - Phone mein installed sabhi apps ke naam.
- `web_search` - Google par kuch search karke results kholo.
- `open_url` - Browser mein website ya link kholo.
- `play_youtube` - YouTube par video/gaana search karke chalao.
- `play_music` - Music app (Spotify/YT Music/JioSaavn) mein gaana chalao.
- `media_control` - Chal rahe music/video ko control karo.
- `set_volume` - Volume badlo. Ya to percent do ya action.
- `set_brightness` - Screen brightness set karo. -1 = auto brightness.
- `torch` - Flashlight/torch on ya off.
- `do_not_disturb` - Do Not Disturb mode on/off.
- `ringer_mode` - Phone ko silent, vibrate ya normal karo.
- `open_settings` - Koi settings page kholo. WiFi/Bluetooth/mobile data on-off ke liye page kholo, phir read_screen aur click_text se switch dabao.
- `set_alarm` - Alarm lagao (24 ghante ka samay).
- `set_timer` - Timer shuru karo.
- `device_status` - Abhi ka samay, tareekh, battery, network aur phone ki jaankari.
- `call` - Kisi contact ya number ko phone call karo.
- `send_sms` - SMS bhejo.
- `send_whatsapp` - WhatsApp par message bhejo.
- `navigate` - Google Maps mein kisi jagah ka raasta shuru karo.
- `open_camera` - Camera kholo.
- `read_screen` - Abhi screen par kya dikh raha hai (texts, buttons) padho. Kisi app ke andar kaam karne se pehle ye use karo.
- `click_text` - Screen par diye gaye text ya label wale button/item par tap karo.
- `tap_position` - Screen par percent position par tap karo (jab text na ho).
- `scroll` - Screen scroll karo.
- `type_text` - Focused ya pehle input box mein text likho.
- `press_key` - System button dabao.
- `wait` - Kuch second ruko (app load hone ke liye).
- `generate_image` - AI se nayi image banao aur gallery mein save karo.
- `remember` - User ke baare mein koi baat hamesha ke liye yaad rakho.
- `forget` - Yaad ki hui baat bhool jao.

## 5. Files ka naksha
| File | Kaam |
|---|---|
| Brain.kt | Gemini se baat, streaming, fallback, tools, prompt, memory |
| Instant.kt | Seedhi commands bina AI ke |
| Device.kt | Phone ke kaam: apps, settings, volume, call, SMS, alarm, navigation |
| JarvisAccessibility.kt | Screen padhna, tap, scroll, type, system keys |
| JarvisService.kt | Background service: wake word, mic, bolna |
| Listeners.kt | Wake word (Vosk) aur command sunna |
| Speaker.kt | Bolna (text-to-speech) |
| ReactorView.kt | Logo wala animated reactor |
| MainActivity.kt / SetupActivity.kt / Ui.kt | Screens aur theme |
| Updater.kt | Auto-update |
| JarvisApp.kt | Settings, memory, model list |
| .github/workflows/build.yml | Canonical GitHub Actions build and release workflow |

## 6. Zaruri permissions
Microphone, Accessibility ("Jarvis Control"), Contacts, Call, SMS, Do Not Disturb, Write settings, Display over apps, Battery optimization off, Install unknown apps (update ke liye).

## 7. Update kaise hota hai
Main branch par successful GitHub Actions build ke baad GitHub Release mein `jarvis.apk` aur `version.json` publish hote hain. App update check ke dauran naya version detect karke APK download aur SHA-256 verify kar sakti hai. Android ki security ke karan installation ke liye user confirmation aur zarurat par "Install unknown apps" permission deni pad sakti hai. Sirf workflow artifact ya feature-branch build in-app updater mein nahi dikhta.

Release signing ke liye original `jarvis.keystore` aur GitHub Actions secret `JARVIS_KS_PASS` / `JARVIS_KEYSTORE_B64` zaruri hain. Inhe kabhi repository mein commit na karein. Keystore kho gaya to existing installed app ke upar compatible update sign karna mumkin nahi ho sakta.

## 8. Jarvis kho na jaye - backup
- `jarvis.keystore` ko kisi surakshit jagah (Drive/pen drive) mein rakhein. Isse kho diya to purani app ke upar update nahi ho payega.
- Automatic backup mein no-password mode ab isi Android installation ke ANDROID_ID se encrypt hota hai; password-protected export mein user password use hota hai. Purane JBK2 no-password backups ko migration ke liye read karne ka fallback rakha gaya hai. Android ID / signing identity badalne (jaise factory reset ya different signing key) par automatic backup restore nahi ho sakta; zarurat ho to password-protected export bana kar safe jagah rakhein.

## 9. Known sawal
- Wake word ke liye ek baar Setup mein model download karna hota hai.
- Hindi bolne ke liye phone mein Hindi TTS voice install honi chahiye.
- Wi-Fi/Bluetooth ka switch Android khud se chalu nahi karne deta; Jarvis panel kholta hai.

## 10. Security and repository notes
- Android system Auto Backup is disabled because Jarvis stores API keys and provides its own encrypted backup flow.
- The boot receiver is not externally exported; Android system broadcasts can still reach it.
- Root-level ZIP files are historical snapshots. The canonical build source is `project/` whenever that directory exists; do not delete old snapshots until a separate backup-retention decision is made.

## 11. Validation notes
- Auto Reel end detection ko supported apps aur phone models par real-device testing ki zarurat hai; UI signals na milne par detection har app/version mein guaranteed nahi hai.
- Release signing configuration ab hard-coded fallback password use nahi karti. Release build tabhi configure hoga jab signing secret aur original keystore dono available hon.
- CI ab release metadata aur reel-loop detection ke JUnit tests chalata hai. Broader Kotlin unit/instrumentation coverage abhi incomplete hai; Instagram/YouTube/Facebook aur alag OEM phones par real-device validation abhi bhi zaruri hai.
