package com.bhupendra.jarvis

/** The list shown in Setup > Mode list: every Jarvis mode, whether it is on, how it works and which command controls it. */
object ModeCatalog {
    class Mode(val name: String, val status: () -> String, val how: String, val commands: String)

    private fun onOff(b: Boolean) = if (b) "ON" else "OFF"

    val all: List<Mode> by lazy {
        listOf(
            Mode("Auto Scroll / Auto Swipe Mode", { AutoMode.describe().let { if (AutoMode.kind == AutoMode.Kind.SCROLL) it else "OFF" } },
                "Instagram, Facebook, browser ya kisi bhi app mein bar-bar scroll ya swipe karta hai. Ye Auto Reel Mode se alag hai: isme video khatam hone ka intezaar nahi hota, bas har kuch second mein scroll hota hai.\nMode chalu karne par Jarvis direction poochta hai (up, down, left, right). Kuch na bataya to har 1 second mein. Aap time bhi bata sakte hain: 0.5 sec, half sec, 1, 2, 3, 19 second, 1 minute.\nMode us app se bandha hai jisme chalu kiya. Jab tak aap band na karein ya wo app band na ho, chalta rehta hai. App band ya Home dabane ke 3 second baad apne aap off ho jata hai.\nMode chalte waqt direction boliye (scroll down, swipe left...) to wo turant ek baar hota hai aur mode chalta rehta hai.",
                "Chalu: 'auto scroll mode on' ya 'auto swipe mode on', phir 'Jarvis scroll down'.\nSeedha: 'auto scroll down mode on'.\nBar-bar: 'scroll down every 3 sec' / 'swipe up every 0.5 sec' / 'every 1 minute'.\nSirf ek baar: 'scroll down 2 sec' ya 'scroll down 1 minute baad' (2 second ya 1 minute baad ek hi baar).\nMode chalte waqt: 'scroll up' (turant ek baar), 'every 5 sec' (speed badalna).\nBand: 'Jarvis stop' ya 'auto scroll mode off'."),
            Mode("Auto Reel / Video / Shorts Mode", { AutoMode.describe().let { if (AutoMode.kind == AutoMode.Kind.REEL) it else "OFF" } },
                "Reel ya short video poora chalne deta hai aur khatam hone par hi agle par jata hai, pehle nahi. Ye Auto Scroll Mode se alag hai.\nProgress bar na ho to replay/end label aur video-frame movement check karta hai; video chalne ke baad frame ruk jaye to agle par jata hai. Agar visual end ka pata na chale to har reel ke liye 45-second fallback swipe hota hai. Bahut lambi videos ke liye 'every 2 min' jaisa fallback badal sakte hain.\nAd wali reel (Sponsored / Ad) turant chhod di jati hai.\nJab tak aap band na karein ya app band na ho, chalta rehta hai. Beech mein 'scroll down' ya 'swipe up' boliye to turant agla reel aata hai aur mode chalta rehta hai.",
                "Chalu: 'auto reel mode on' ya 'auto shorts mode on' ya 'auto video mode on', phir 'Jarvis scroll down' ya 'Jarvis swipe up'.\nBeech mein turant agla: 'scroll down' / 'swipe up'.\nBand: 'Jarvis stop' ya 'auto reel mode off'."),
            Mode("Ad Auto-Skip Mode", { onOff(Prefs.autoSkipAds) },
                "YouTube jaise apps mein 'Skip ad' button dikhte hi dabata hai. Instagram, Facebook, YouTube Shorts mein Sponsored ya Ad wali reel aaye to swipe karke agli par chala jata hai.",
                "'auto skip on' / 'auto skip off'. Abhi dabana ho to: 'skip ad'."),
            Mode("Strict Mode", { onOff(Prefs.strictMode) },
                "On hone par AI phone mein apne se tap, typing ya screen ke kaam nahi karta. Sirf pakke commands chalte hain. Galat kaam ka khatra kam hota hai.",
                "'strict mode on' / 'strict mode off'."),
            Mode("Continue Mode", { onOff(Prefs.continueMode) },
                "Ek baar chalu karne ke baad lagatar sunta rehta hai. Sirf wahi vaakya chalte hain jinme 'Jarvis' shabd ho, baaki sab ignore. Ye tab tak band nahi hota jab tak aap 'continue mode off' na bolein ya notification ke Mode button se band na karein.",
                "'continue mode on' / 'continue mode off'."),
            Mode("Fast Wake Mode", { onOff(Prefs.fastWake) },
                "'Jarvis' sunte hi turant sunna shuru. Tez hai par kabhi kabhi galti se jag sakta hai.",
                "'fast wake on' / 'fast wake off'."),
            Mode("Hand Icon Mode", { onOff(Prefs.showHand) },
                "Jarvis jahan tap ya swipe karta hai wahan ek haath ka nishan dikhta hai, taaki aap dekh sakein wo kya kar raha hai.",
                "'hand icon on' / 'hand icon off'."),
            Mode("Search Mode (AI chat)", { onOff(Prefs.chatSearch) },
                "On hone par AI chat har sawal ke liye web search bhi karta hai. Off mein sirf taaza khabar, daam, mausam jaise sawalon par search hota hai.",
                "AI chat ke model menu se on / off."),
            Mode("Game / Screen Task Mode", { if (GameAgent.running) "ON" else "OFF" },
                "Jarvis screenshot dekhkar game khelta hai ya screen par diya hua kaam karta hai, jab tak aap rok na dein. Har step par internet aur AI lagta hai, isliye dheere ya turn-based game ke liye behtar.",
                "'is screen par game khelo' ya 'is screen par ... karo'. Rokne ke liye: 'Jarvis' phir 'stop'.")
        )
    }
}
