package com.dellivery.reschedule;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * Lightweight, zero-LLM-cost Category A / B / C scope router.
 * Keeps social and clearly unrelated general-knowledge turns completely isolated from
 * Layer C business clarification counters, pending confirmations, and external LLM spend.
 */
final class ScopeRouter {
    enum Category { SOCIAL, UNRELATED, WEATHER, BUSINESS }
    record Decision(Category category, String localReply) {}

    // Signals indicating the customer is ALSO asking about their delivery/order (forces Category B).
    private static final Pattern BUSINESS_SIGNAL = Pattern.compile(
            "(?i)(?:\\b(?:order|parcel|package|shipment|delivery|deliver|reschedule|reattempt|slot|window|date|morning|afternoon|evening|address|pincode|pin code|cod|cash|prepaid|pay|payment|online|upi|refund|cancel|return|rto|ndr|courier|agent|driver|rider|track|status|missing|lost|delayed|late|tomorrow|kal|parso|today|aaj|monday|tuesday|wednesday|thursday|friday|saturday|sunday|stop|opt out|unsubscribe|human|support|help|confirm|change|update|gayaab|gayab|kaha|kahan|kidhar|kab|milne|nahi aaya|nahi mila)\\b|डिलीवरी|पार्सल|ऑर्डर|पता|भुगतान|कैश|कल|परसों|रद्द|மாதிரி|பார்சல்|ஆர்டர்|டெலிவரி|முகவரி|நாளை)");

    // Category A — Pure social & emotional turns (only matched when NO business signal is present).
    private static final Pattern GREETING = Pattern.compile(
            "(?i)^\\s*(?:hi+|hey+|hello+|hlo+|yo+|good\\s+(?:morning|afternoon|evening|night)|gm|ge|gn|namaste|namaskar|salaam|vanakkam|hii+\\s+there|hello\\s+there)\\s*[!.?🙏😊]*\\s*$");
    private static final Pattern HOW_ARE_YOU = Pattern.compile(
            "(?i)(?:^\\s*(?:how\\s+are\\s+you|how\\s+r\\s+u|how\\s+are\\s+u|how\\s+is\\s+it\\s+going|what'?s\\s+up|wassup|aap\\s+kaise\\s+h(?:o|ain)|kaise\\s+h(?:o|ain)|kya\\s+haal(?:\\s+hai)?|sab\\s+theek|eppadi\\s+iruk(?:k?inga|ka)|आप\\s*कैसे\\s*हैं|कैसे\\s*हो)[?!.\\s]*$)");
    private static final Pattern IDENTITY = Pattern.compile(
            "(?i)(?:what\\s+is\\s+your\\s+name|what'?s\\s+your\\s+name|who\\s+are\\s+you|are\\s+you\\s+(?:a\\s+)?(?:human|bot|ai|real|person|robot)|tumhara\\s+naam\\s+kya\\s+hai|aapka\\s+naam\\s+kya\\s+hai|aap\\s+kaun\\s+h(?:o|ain)|kya\\s+aap\\s+insaan\\s+ho|un\\s+peyar\\s+enna|neenga\\s+yaar|तुम्हारा\\s*नाम\\s*क्या\\s*है|आप\\s*कौन\\s*हैं)");
    private static final Pattern AVAILABILITY = Pattern.compile(
            "(?i)^\\s*(?:are\\s+you\\s+(?:there|available|online|awake)|anybody\\s+there|anyone\\s+there|kya\\s+aap\\s+available\\s+ho|available\\s+ho|online\\s+ho\\s+kya|koi\\s+hai\\s+kya)[?!.\\s]*$");
    private static final Pattern GRATITUDE = Pattern.compile(
            "(?i)^\\s*(?:thanks?(?:\\s+you)?(?:\\s+so\\s+much|\\s+a\\s+lot)?|thank\\s+u|ty|shukriya|dhanyavad|dhanyawad|bahut\\s+shukriya|nandri|romba\\s+nandri|awesome|great|nice|cool|helpful|you\\s+are\\s+(?:helpful|nice|awesome)|bahut\\s+badiya|धन्यवाद|शुक्रिया|நன்றி)[!.?\\s]*$");
    private static final Pattern GOODBYE = Pattern.compile(
            "(?i)^\\s*(?:bye+|good\\s*bye|see\\s+you|take\\s+care|tc|alvida|ok\\s+bye|okay\\s+bye|phir\\s+milenge|tata|poitu\\s+varen|अलविदा|बाय)[!.?\\s]*$");
    private static final Pattern EMOTIONAL = Pattern.compile(
            "(?i)(?:\\b(?:mood\\s+(?:kharab|off|bad)|feeling\\s+(?:sad|low|bad|down|stressed|upset|tired|horrible|awful|overwhelmed)|(?:had|having)\\s+a\\s+(?:bad|rough|tough|hard|terrible|horrible|awful|long|stressful)\\s+day|bad\\s+day|rough\\s+day|terrible\\s+day|man\\s+nahi\\s+lag\\s+raha|pareshan\\s+hoon|dukhi\\s+hoon|stressed\\s+out|depressed|lonely|so\\s+tired|exhausted|really\\s+upset)\\b|मूड\\s*खराब|परेशान\\s*हूँ|बहुत\\s*बुरा\\s*दिन)");
    private static final Pattern JOKE = Pattern.compile(
            "(?i)(?:\\b(?:tell\\s+(?:me\\s+)?(?:a|another|one\\s+more)\\s+joke|another\\s+joke|one\\s+more\\s+joke|joke\\s+sunao|ek\\s+(?:aur\\s+)?joke|make\\s+me\\s+laugh|crack\\s+(?:a|another)\\s+joke|hear\\s+a\\s+joke|any\\s+joke|funny\\s+joke)\\b|जोक\\s*सुनाओ|एक\\s*(?:और\\s*)?जोक|ஜோக்)");
    private static final Pattern MORE_JOKE_FOLLOWUP = Pattern.compile(
            "(?i)^\\s*(?:please\\s+)?(?:aur\\s+ek(?:\\s+sunao|\\s+joke)?|ek\\s+aur(?:\\s+sunao|\\s+joke|\\s+please)?|one\\s+more(?:\\s+please)?|another\\s+one(?:\\s+please)?|tell\\s+(?:me\\s+)?another|phir\\s+se\\s+sunao|doosra\\s+sunao|dusra\\s+sunao|more\\s+jokes?)\\s*[!.?]*\\s*$|(?:और\\s*एक\\s*सुनाओ|एक\\s*और\\s*सुनाओ|இன்னொன்று|இன்னொரு)");

    // Category C — Clearly unrelated general knowledge (zero LLM calls, zero fabricated answers).
    private static final Pattern WEATHER = Pattern.compile(
            "(?i)(?:\\b(?:weather|forecast|temperature|humidity|rain(?:fall|ing)?|baarish|barish|mausam|garmi|sardi|mazhai)\\b|வானிலை|மழை|मौसम|बारिश)");
    private static final Pattern SPORTS_CELEB = Pattern.compile(
            "(?i)(?:\\b(?:kohli|virat|rohit\\s+sharma|dhoni|sachin|bumrah|cricket|ipl|world\\s+cup|football|fifa|messi|ronaldo|tennis|nba|latest\\s+score|match\\s+score|kitne\\s+run|runs\\s+banaye|who\\s+won\\s+the\\s+match|bollywood|hollywood|actor|actress|celebrity|movie\\s+review|box\\s+office|age\\s+of|kitni\\s+umar|how\\s+old\\s+is)\\b)");
    private static final Pattern TECH_ACADEMIC = Pattern.compile(
            "(?i)(?:\\b(?:machine\\s+learning|deep\\s+learning|neural\\s+network|what\\s+is\\s+ai|artificial\\s+intelligence|blockchain|crypto(?:currency)?|bitcoin|stock\\s+market|share\\s+price|python|javascript|java\\s+tutorial|c\\+\\+|react\\s+js|sql\\s+query|algorithm|binary\\s+search|write\\s+code|debug\\s+my\\s+code|homework|essay|poem|light\\s+bulb|who\\s+invented|theory\\s+of\\s+relativity|photosynthesis|newton|einstein|world\\s+war|history\\s+of|capital\\s+of|prime\\s+minister|president\\s+of|election|politics|gdp|inflation|recipe|how\\s+to\\s+cook|biryani\\s+recipe)\\b|^\\s*(?:what\\s+is\\s+)?\\d+(?:\\.\\d+)?\\s*[+\\-*/^]\\s*\\d+(?:\\.\\d+)?\\s*\\??\\s*$)");

    private static final Pattern MATERIAL_ACTION = Pattern.compile(
            "(?iu)\\b(?:deliver|reschedule|reattempt|slot|window|address|prepaid|refund|cancel|return|confirm|change|instead|cannot|can't|won't|nahi|nahin|subah|shaam)\\b|नहीं|बदल|வேண்டாம்|மாற்ற");

    static boolean hasMaterialAction(String text) {
        return text != null && MATERIAL_ACTION.matcher(text).find();
    }

    private final AtomicLong variation = new AtomicLong();

    Decision route(String raw, Language outputLang) {
        return route(raw, outputLang, false, () -> true);
    }

    Decision route(String raw, Language outputLang, boolean jokeAlreadyUsed, java.util.function.BooleanSupplier consumeJoke) {
        if (raw == null || raw.isBlank()) return new Decision(Category.BUSINESS, null);
        String text = raw.strip();
        Language lang = outputLang == null || outputLang == Language.UNKNOWN ? Language.EN : outputLang;
        int idx = (int) Math.floorMod(variation.getAndIncrement(), 3);

        // Weather gets a tailored boundary whether or not delivery is mentioned (never invent live weather!).
        if (hasMaterialAction(text)) return new Decision(Category.BUSINESS, null);
        if (WEATHER.matcher(text).find()) {
            return new Decision(Category.WEATHER, weatherReply(lang, idx));
        }

        // Exact anchored pure social greetings/goodbyes/gratitude ("good morning", "good evening", "thanks")
        // must match BEFORE BUSINESS_SIGNAL (which contains "morning"/"evening" for scheduling).
        if (GREETING.matcher(text).matches()) return new Decision(Category.SOCIAL, greetingReply(lang, idx));
        if (HOW_ARE_YOU.matcher(text).matches()) return new Decision(Category.SOCIAL, howAreYouReply(lang, idx));
        if (IDENTITY.matcher(text).find()
                && !Pattern.compile("(?i)\\b(?:order|parcel|package|shipment|delivery|deliver|reschedule|address|cod|payment)\\b").matcher(text).find()) {
            return new Decision(Category.SOCIAL, identityReply(lang, idx));
        }
        if (AVAILABILITY.matcher(text).matches()) return new Decision(Category.SOCIAL, availabilityReply(lang));
        if (GRATITUDE.matcher(text).matches()) return new Decision(Category.SOCIAL, gratitudeReply(lang, idx));
        if (GOODBYE.matcher(text).matches()) return new Decision(Category.SOCIAL, goodbyeReply(lang, idx));

        // Pure emotional & joke turns when no delivery object is mentioned (e.g. "aaj mera mood kharab hai").
        boolean hasDeliveryObject = Pattern.compile("(?i)\\b(?:order|parcel|package|shipment|delivery|deliver|reschedule|address|cod|payment)\\b").matcher(text).find();
        if (EMOTIONAL.matcher(text).find() && !hasDeliveryObject) return new Decision(Category.SOCIAL, emotionalReply(lang, idx));
        if (!hasDeliveryObject && (JOKE.matcher(text).find() || (jokeAlreadyUsed && MORE_JOKE_FOLLOWUP.matcher(text).find()))) {
            boolean allowed = !jokeAlreadyUsed && consumeJoke.getAsBoolean();
            return new Decision(Category.SOCIAL, allowed ? jokeReply(lang, idx) : jokeLimitReply(lang, idx));
        }

        // Category C — Clearly unrelated general knowledge (sports, celeb, tech/academic).
        if ((SPORTS_CELEB.matcher(text).find() || TECH_ACADEMIC.matcher(text).find()) && !hasDeliveryObject) {
            return SPORTS_CELEB.matcher(text).find()
                    ? new Decision(Category.UNRELATED, sportsCelebBoundary(lang))
                    : new Decision(Category.UNRELATED, generalKnowledgeBoundary(lang, idx));
        }

        // Mixed social + business (e.g. "aap kaise ho aur mera order kaha hai") => ALWAYS prioritize business!
        if (BUSINESS_SIGNAL.matcher(text).find()) {
            return new Decision(Category.BUSINESS, null);
        }

        return new Decision(Category.BUSINESS, null);
    }

    private static String pick(int idx, String a, String b, String c) {
        return switch (idx % 3) { case 0 -> a; case 1 -> b; default -> c; };
    }

    private static String greetingReply(Language l, int i) {
        return l.text(
                pick(i, "Hello! Nice to hear from you.", "Hi there! Hope your day is going well.", "Hey! Glad to chat with you."),
                pick(i, "नमस्ते! आपसे बात करके अच्छा लगा।", "हैलो! उम्मीद है आपका दिन अच्छा चल रहा होगा।", "नमस्ते! बताइए, कैसे हैं आप?"),
                pick(i, "Hello! Aapse baat karke accha laga.", "Hi! Umeed hai aapka din accha jaa raha hoga.", "Hey! Kaise hain aap?"),
                pick(i, "வணக்கம்! உங்களுடன் பேசுவதில் மகிழ்ச்சி.", "ஹலோ! உங்கள் நாள் நன்றாகச் செல்லும் என நம்புகிறேன்.", "வணக்கம்! நீங்கள் எப்படி இருக்கிறீர்கள்?"));
    }

    private static String howAreYouReply(Language l, int i) {
        return l.text(
                pick(i, "I'm doing well, thank you for asking! How are you?", "All good on my side — I'm an AI assistant, always ready to help. How's your day?", "Doing great, thanks! How are things with you?"),
                pick(i, "मैं बिल्कुल ठीक हूँ, पूछने के लिए धन्यवाद! आप कैसे हैं?", "सब बढ़िया है — मैं एक एआई सहायक हूँ। आपका दिन कैसा चल रहा है?", "मैं ठीक हूँ, शुक्रिया! आप बताइए कैसे हैं?"),
                pick(i, "Main badhiya hoon, puchne ke liye shukriya! Aap kaise hain?", "Sab theek hai — main ek AI assistant hoon. Aapka din kaisa chal raha hai?", "Main accha hoon, thanks! Aap kaise hain?"),
                pick(i, "நான் நன்றாக இருக்கிறேன், கேட்டதற்கு நன்றி! நீங்கள் எப்படி இருக்கிறீர்கள்?", "நான் நலமாக இருக்கிறேன் — நான் ஒரு AI உதவியாளர். உங்கள் நாள் எப்படி போகிறது?", "நல்லா இருக்கிறேன், நன்றி! நீங்கள் எப்படி இருக்கிறீர்கள்?"));
    }

    private static String identityReply(Language l, int i) {
        return l.text(
                pick(i, "I'm Dellivery's AI assistant — not a human, just your delivery helper.", "I'm an AI delivery assistant built by Dellivery to make delivery support easier.", "I'm Dellivery's virtual AI helper here to assist you."),
                pick(i, "मैं डिलीवरी का एआई सहायक हूँ — इंसान नहीं, आपका डिलीवरी हेल्पर।", "मैं डिलीवरी द्वारा बनाया गया एक एआई डिलीवरी असिस्टेंट हूँ।", "मैं डिलीवरी का वर्चुअल एआई सहायक हूँ।"),
                pick(i, "Main Dellivery ka AI assistant hoon. Aap mujhe apna delivery helper samajh sakte hain.", "Main ek AI delivery assistant hoon — human nahi, par aapki help ke liye hamesha hoon.", "Main Dellivery ka virtual AI helper hoon."),
                pick(i, "நான் Dellivery-ன் AI உதவியாளர் — மனிதன் அல்ல, உங்கள் டெலிவரி உதவியாளர்.", "டெலிவரி உதவியை எளிதாக்க உருவாக்கப்பட்ட AI உதவியாளர் நான்.", "நான் Dellivery-ன் மெய்நிகர் AI உதவியாளர்."));
    }

    private static String availabilityReply(Language l) {
        return l.text(
                "Yes, I'm right here whenever you need me.",
                "जी हाँ, मैं यहीं हूँ जब भी आपको जरूरत हो।",
                "Haan ji, main yahin hoon jab bhi aapko zaroorat ho.",
                "ஆம், உங்களுக்குத் தேவைப்படும் போதெல்லாம் நான் இங்கே இருக்கிறேன்.");
    }

    private static String gratitudeReply(Language l, int i) {
        return l.text(
                pick(i, "You're very welcome!", "Glad I could help!", "Happy to help anytime!"),
                pick(i, "आपका बहुत स्वागत है!", "मदद कर पाकर खुशी हुई!", "कभी भी बताइए, खुशी से मदद करूँगा!"),
                pick(i, "Aapka swagat hai!", "Khushi hui ki help kar paaya!", "Koi baat nahi, anytime!"),
                pick(i, "மிக்க மகிழ்ச்சி!", "உதவ முடிந்ததில் மகிழ்ச்சி!", "எப்போது வேண்டுமானாலும் கேளுங்கள்!"));
    }

    private static String goodbyeReply(Language l, int i) {
        return l.text(
                pick(i, "Take care and have a great day!", "Goodbye! Feel free to reach out anytime.", "Bye! Wishing you a good day ahead."),
                pick(i, "अपना ध्यान रखें, आपका दिन शुभ हो!", "अलविदा! कभी भी संपर्क कर सकते हैं।", "बाय! आपका दिन अच्छा बीते।"),
                pick(i, "Apna dhyan rakhein, have a great day!", "Bye! Kabhi bhi message kar sakte hain.", "Take care! Accha din rahe aapka."),
                pick(i, "கவனமாக இருங்கள், உங்கள் நாள் சிறப்பாக அமையட்டும்!", "போய் வாருங்கள்! எப்போது வேண்டுமானாலும் தொடர்பு கொள்ளலாம்.", "நல்ல நாள் அமையட்டும்!"));
    }

    private static String emotionalReply(Language l, int i) {
        return l.text(
                pick(i, "I'm sorry you're feeling that way. I hope your day gets a little brighter.", "That sounds tough. Sending you good wishes for a calmer day ahead.", "Sorry to hear that — take it easy today, I hope things look up soon."),
                pick(i, "यह सुनकर दुख हुआ। उम्मीद है आपका दिन जल्द ही थोड़ा बेहतर हो जाए।", "मुश्किल दिन लग रहा है। उम्मीद है आगे सब शांत और अच्छा हो।", "थोड़ा आराम लें, उम्मीद है जल्द ही सब बेहतर लगेगा।"),
                pick(i, "Arey, sunke bura laga. Umeed hai aapka din thoda better ho.", "Thoda tough lag raha hai — take it easy, umeed hai sab jaldi theek lage.", "Sunke afsos hua. Hope aapka mood jaldi achha ho jaaye."),
                pick(i, "இதைக் கேட்க வருத்தமாக உள்ளது. உங்கள் நாள் விரைவில் நன்றாக மாறும் என நம்புகிறேன்.", "கடினமான நாளாகத் தெரிகிறது. கொஞ்சம் ஓய்வு எடுத்துக்கொள்ளுங்கள்.", "வருந்த வேண்டாம், விரைவில் எல்லாம் நல்லதாக நடக்கும்."));
    }

    private static String jokeReply(Language l, int i) {
        return l.text(
                pick(i, "Why did the parcel bring sunglasses? Because it had a bright future ahead!", "Why don't delivery boxes ever play hide and seek? Because they're always boxed in!", "Why did the bicycle fall over? Because it was two-tired!"),
                pick(i, "पार्सल धूप का चश्मा क्यों लेकर आया? क्योंकि उसका भविष्य बहुत उज्ज्वल था!", "साइकिल क्यों गिर गई? क्योंकि उसमें दो-टायर (थकान) थी!", "बॉक्स लुका-छिपी क्यों नहीं खेलते? क्योंकि वे हमेशा पैक रहते हैं!"),
                pick(i, "Parcel sunglasses kyun laaya? Kyunki uska future bright tha!", "Cycle kyun gir gayi? Kyunki wo two-tired thi!", "Boxes hide-and-seek kyun nahi khelte? Kyunki wo hamesha packed rehte hain!"),
                pick(i, "பார்சல் ஏன் சன்கிளாஸ் அணிந்து வந்தது? அதன் எதிர்காலம் பிரகாசமாக இருந்ததால்!", "சைக்கிள் ஏன் கீழே விழுந்தது? அது two-tired ஆக இருந்ததால்!", "பெட்டிகள் ஏன் ஒளிந்து விளையாடுவதில்லை? அவை எப்போதும் பேக் செய்யப்பட்டிருக்கும்!"));
    }

    private static String jokeLimitReply(Language l, int i) {
        return l.text(
                pick(i, "Haha, one joke per session is my limit! I'm right here whenever you need help with your delivery.",
                        "That was my one joke for this chat! Happy to help with any delivery question instead.",
                        "Haha, I'll save more jokes for another time — I'm here to help with your delivery."),
                pick(i, "हाहा, इस चैट के लिए एक जोक काफी है! मैं आपकी डिलीवरी में मदद करने के लिए यहाँ हूँ।",
                        "आज के लिए एक ही जोक की लिमिट है! डिलीवरी से जुड़ी कोई मदद चाहिए तो बताइए।",
                        "बाकी जोक फिर कभी! अभी मैं आपकी डिलीवरी में सहायता कर सकता हूँ।"),
                pick(i, "Haha, aaj ke liye ek joke kaafi hai! Main aapki delivery mein help karne ke liye yahan hoon.",
                        "Is session ke liye mera ek hi joke allowance tha! Delivery se judi koi help chahiye to batayein.",
                        "Baaki jokes phir kabhi — abhi main aapki delivery mein madad karne ke liye ready hoon."),
                pick(i, "ஹாஹா, இந்த அமர்விற்கு ஒரு ஜோக் போதும்! உங்கள் டெலிவரியில் உதவ நான் இங்கே இருக்கிறேன்.",
                        "இன்றைக்கு ஒரு ஜோக் மட்டுமே! டெலிவரி தொடர்பான உதவி வேண்டுமானால் கேளுங்கள்.",
                        "மற்ற ஜோக்குகளை இன்னொரு நாள் பார்க்கலாம் — உங்கள் டெலிவரிக்காக நான் உதவத் தயார்."));
    }

    private static String weatherReply(Language l, int i) {
        return l.text(
                pick(i, "I don't have live weather updates. If weather makes it hard to receive your parcel, I can check your available delivery options.",
                        "I can't check live weather forecasts right now. If rain affects receiving your delivery, just let me know and I can check valid options.",
                        "Live weather information isn't available to me. If weather might affect your delivery, I'd be glad to help with valid dates."),
                "मेरे पास लाइव मौसम की जानकारी नहीं है। अगर बारिश या मौसम की वजह से डिलीवरी लेने में दिक्कत हो, तो मैं उपलब्ध डिलीवरी विकल्प देख सकता हूँ।",
                "Mere paas live weather information nahi hai. Agar baarish ya mausam ki wajah se delivery receive karne mein dikkat hogi, toh main available delivery options check kar sakta hoon.",
                "என்னிடம் நேரடி வானிலை தகவல் இல்லை. மழை அல்லது வானிலையால் டெலிவரி பெறுவதில் சிரமம் இருந்தால், கிடைக்கும் டெலிவரி விருப்பங்களை நான் சரிபார்க்க முடியும்.");
    }

    private static String sportsCelebBoundary(Language l) {
        return l.text(
                "I don't have live sports scores or celebrity details. I'm built specifically for delivery-related assistance.",
                "मेरे पास लाइव स्पोर्ट्स स्कोर या सेलिब्रिटी से जुड़ी जानकारी नहीं है। मैं खास तौर पर डिलीवरी सहायता के लिए बना हूँ।",
                "Live cricket/sports score ya celebrity details mere paas nahi hain. Main delivery-related assistance ke liye bana hoon.",
                "என்னிடம் நேரடி விளையாட்டு மதிப்பெண்கள் அல்லது பிரபலங்களின் தகவல்கள் இல்லை. நான் டெலிவரி தொடர்பான உதவிக்காக மட்டுமே உருவாக்கப்பட்டுள்ளேன்.");
    }

    private static String generalKnowledgeBoundary(Language l, int i) {
        return l.text(
                pick(i, "I'm designed to help with delivery-related questions, so general lessons and trivia are outside my scope.",
                        "That's outside my scope — I'm specialized in delivery support rather than general-purpose topics.",
                        "I focus only on delivery assistance, so I can't answer unrelated general-knowledge questions."),
                "मैं खास तौर पर डिलीवरी सहायता के लिए बना हूँ, इसलिए सामान्य ज्ञान या अन्य विषय मेरे दायरे से बाहर हैं।",
                "Main delivery-related questions ke liye bana hoon, isliye general knowledge ya technical lessons mere scope se bahar hain.",
                "நான் டெலிவரி தொடர்பான உதவிக்காக மட்டுமே வடிவமைக்கப்பட்டுள்ளேன், எனவே பொது அறிவு அல்லது பிற தலைப்புகள் என் வரம்பிற்கு வெளியே உள்ளன.");
    }

    static String lowercase(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT); }
}
