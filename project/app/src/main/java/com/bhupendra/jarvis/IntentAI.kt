package com.bhupendra.jarvis

/**
 * Understands what the user means the way a person would: from the whole conversation and the project's state, not from keywords.
 * One short AI call picks ONE of: ANSWER, NEW, CHANGE, APK, FIX_APK, RUN, DELETE. When the call fails, the old rules decide.
 */
object IntentAI {
    private val LABEL = Regex("\\b(FIX_APK|ANSWER|CHANGE|NEW|APK|RUN|DELETE)\\b")

    private const val SYSTEM = "Tum intent classifier ho. User ke naye message ka matlab batao, poori baatcheet aur project ki halat dekhkar, jaise ek samajhdar insaan samajhta hai. " +
        "Sirf ek label likho, kuch aur nahi:\n" +
        "ANSWER = sawal, samjhana, baatcheet, salah, padhai, jaankari, image banana, phone ka command, ya koi bhi kaam jisme project ka code badalna nahi hai. Sawal ho (kaise, kyun, kya, ya sirf poochh raha ho) to ANSWER, chahe code ya apk ka zikr ho.\n" +
        "NEW = bilkul naya app / website / game / tool banana jo kisi maujooda project ka hissa nahi hai.\n" +
        "CHANGE = maujooda project mein code banana, naya feature, design badalna, bug ya error theek karna (ye bhi jab user error ki line de ya 'isse theek karo' kahe), ya diye gaye code / file / image se kuch banana.\n" +
        "APK = user ne sirf APK ya install link banane ko kaha, kuch badalne ko nahi.\n" +
        "FIX_APK = pehle kuch theek ya badalna hai, aur uske baad APK bhi banana hai.\n" +
        "RUN = sirf chalana ya preview dikhana.\n" +
        "DELETE = project ki kisi file ko hatane ya delete karne ko kaha.\n" +
        "Pichhle messages se 'ise', 'isko', 'ye wala' ka matlab samjho."

    /** Returns one label, or "" when the AI could not decide (the old rules then apply). */
    fun classify(history: String, projectState: String, prompt: String, hasAttachment: Boolean): String {
        return try {
            val q = "PROJECT: $projectState\n" + (if (history.isNotBlank()) "PICHHLI BAATCHEET:\n$history\n" else "") +
                (if (hasAttachment) "(user ne saath mein file ya image attach ki hai)\n" else "") + "NAYA MESSAGE: " + prompt.take(4000) + "\n\nLabel:"
            val out = AiChatEngine.quick(q, SYSTEM)
            LABEL.find(out.uppercase())?.value ?: ""
        } catch (_: Exception) { "" }
    }
}
