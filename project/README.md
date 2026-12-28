# JARVIS - Poori Guide (is file mein sab kuch hai)

## 1. Jarvis kya hai
Android phone ke andar chalne wala voice assistant. "Jarvis" bolne par sunta hai, Gemini AI se samajhta hai (jab zarurat ho), aur phone ko khud chalata hai. Package: `com.bhupendra.jarvis`.

## 2. Kaise kaam karta hai (flow)
1. Wake word "Jarvis" (Vosk, offline) ya reactor dabane par mic on hota hai; Bluetooth headset mic route tayyar hone ke baad hi capture shuru hota hai.
2. Aapki awaz text banti hai (Google speech); mixed Hindi-English ke liye online recognition default hai. Setup mein offline recognition chunein agar privacy zyada zaroori ho, lekin accuracy device ke installed Hindi model par depend karegi.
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

## 5. Screen samajhna
- `screen par kya hai` - Current app aur visible text ko phone par locally padho.
- `app ke controls batao` / `settings kahan hain` - Visible controls aur positions, saath hi app ke pehle dekhe gaye controls/steps dikhata hai.
- `screen samjhao` - Ek baar current screenshot ko configured AI se explain karwata hai; private app screens par iska istemal na karein.
- Setup mein Android ke **Jarvis Control (Accessibility)** ko khud enable karna hota hai. Android screen-casting/MediaProjection consent ko app ya assistant bypass nahi kar sakta.

## 6. Files ka naksha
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
| .github/workflows/release.yml | GitHub par APK banana |

## 6. Zaruri permissions
Microphone, Accessibility ("Jarvis Control"), Contacts, Call, SMS, Do Not Disturb, Write settings, Display over apps, Battery optimization off, Install unknown apps (update ke liye).

## 7. Update kaise hota hai
GitHub repo mein ZIP upload -> Actions build -> Releases mein `jarvis.apk` + `version.json`. App har 6 ghante mein `version.json` dekhti hai aur naya APK khud install karti hai (repo public honi chahiye). Signing key (`jarvis.keystore`) hamesha wahi rakhein, warna update install nahi hoga.

## 8. Jarvis kho na jaye - backup
- `jarvis.keystore` ko kisi surakshit jagah (Drive/pen drive) mein rakhein. Isse kho diya to purani app ke upar update nahi ho payega.
- `Jarvis-all-code.txt` aur `jarvis-repo-upload.zip` sambhal kar rakhein.
- API key aur yaaddasht (memories) sirf phone ke andar hain; app uninstall karne par mit jati hain.

## 9. Known sawal
- Wake word ke liye ek baar Setup mein model download karna hota hai.
- Hindi bolne ke liye phone mein Hindi TTS voice install honi chahiye.
- Wi-Fi/Bluetooth ka switch Android khud se chalu nahi karne deta; Jarvis panel kholta hai.
