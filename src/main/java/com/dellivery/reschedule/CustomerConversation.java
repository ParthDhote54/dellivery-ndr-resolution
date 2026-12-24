package com.dellivery.reschedule;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

/** Customer-channel interpretation. These turns never provide consent or claim a remote effect. */
final class CustomerConversation {
    enum Topic { GREETING, CHECK_IN, IDENTITY, THANKS, GOODBYE, COD, RTO, IST, CALENDAR,
        STATUS, MISSED, FRUSTRATION, PRIVACY, KEEP_ORDER, AMBIGUOUS, OFF_TOPIC, ARITHMETIC, FOLLOW_UP }

    private static final String DAYS="day after tomorrow|tomorrow|today|parso|परसों|நாளை மறுநாள்|நாளை|இன்று|monday|tuesday|wednesday|thursday|friday|saturday|sunday|[0-9]{4}-[0-9]{2}-[0-9]{2}";
    private static final Pattern DAY=Pattern.compile("(?<![\\p{L}\\p{M}\\p{N}])(?:"+DAYS+")(?![\\p{L}\\p{M}\\p{N}])");
    private static final Pattern PARTIAL_DAY=Pattern.compile("(?iu)^(?:(?:please )?(?:can you |could you |would you |please )?(?:deliver|come|send)(?: my parcel| the parcel| it)?(?: on| for)? +)?("+DAYS+")(?:(?: works(?: for me)?| is better| please| ko bhej dijiye| ko bhejna| को भेजिए| அனுப்புங்கள்))?$");
    private static final Pattern ARITHMETIC=Pattern.compile("^(?:(?:what is|calculate|कितना है|எவ்வளவு) )?([0-9]{1,3})\\s*([+×*−-])\\s*([0-9]{1,3})[?？]?$");

    private CustomerConversation() {}

    static Topic topic(String raw) {
        String s=NaturalConversation.phrase(raw).replaceAll("[?？]+$","").strip();
        if(s.matches("(?:hi+|hey+|hello+|helo|hii+|good morning|good afternoon|good evening|namaste|namaskar|नमस्ते|नमस्कार|வணக்கம்)(?: bhai| ji| there)?"))
            return Topic.GREETING;
        if(s.matches("(?:and )?(?:how are (?:you|u)(?: doing)?|how's it going|how do you do|kaise ho|aap kaise hain|आप कैसे हैं|कैसे हो|எப்படி இருக்கிறீர்கள்|நலமா)"))
            return Topic.CHECK_IN;
        if(s.matches("(?:who (?:are you|am i (?:speaking|talking) to)|what are you|are you (?:a human|human|a bot|ai)|what can you (?:do|help with)|aap kaun ho|aap (?:bot|human) ho|tum kaun ho|आप कौन हैं|क्या आप इंसान हैं|நீங்கள் யார்|நீங்கள் மனிதரா)"))
            return Topic.IDENTITY;
        if(s.matches("(?:thanks|thank you|thankyou|thx|shukriya|धन्यवाद|शुक्रिया|நன்றி)(?: so much| a lot| for your help| that'?s all| बस| போதும்)?|(?:you are|you're) (?:quite |very )?helpful"))
            return Topic.THANKS;
        if(s.matches("(?:bye+|goodbye|good bye|see you|take care|alvida|अलविदा|फिर मिलेंगे|பிரியாவிடை|பிறகு சந்திப்போம்)"))
            return Topic.GOODBYE;
        if(s.matches("(?:what (?:is|does) (?:cod|cash on delivery)(?: mean| stand for)?|cod(?: ka matlab kya hai| kya hai| का मतलब क्या है| क्या है| என்றால் என்ன)?|कैश ऑन डिलीवरी क्या है|பணம் கொடுத்து பெறுவது என்றால் என்ன)"))
            return Topic.COD;
        if(s.matches("(?:what (?:is|does) rto(?: mean| stand for)?|rto(?: kya hai| का मतलब क्या है| क्या है| என்றால் என்ன))"))
            return Topic.RTO;
        if(s.matches("(?:what (?:is|does) ist(?: mean| stand for)?|what time zone (?:are you using|do you use)|ist(?: kya hai| क्या है| என்றால் என்ன))"))
            return Topic.IST;
        if(s.matches("what does that mean|can you explain that|say that another way|iska matlab kya hai|इसका क्या मतलब है|அதற்கு என்ன அர்த்தம்"))
            return Topic.FOLLOW_UP;
        if(s.matches("(?:what date is (?:it|today|tomorrow|the day after tomorrow)|what is (?:today's|tomorrow's) date|what(?:'s| is) the date(?: (?:today|tomorrow))?|wait what date is tomorrow|(?:aaj|kal) (?:ka|ki) (?:date|tarikh) kya hai|(?:आज|कल) (?:की )?तारीख क्या है|(?:இன்று|நாளை) என்ன தேதி)"))
            return Topic.CALENDAR;
        if(s.matches(".*(?:driver|courier|rider|delivery (?:person|agent|boy)|ड्राइवर|டிரைவர்).*(?:phone|number|mobile|फोन|नंबर|எண்).*")
                ||s.matches(".*(?:phone|mobile|number|फोन|नंबर|எண்).*(?:driver|courier|rider|ड्राइवर|டிரைவர்).*"))
            return Topic.PRIVACY;
        if(s.matches("(?:please )?(?:do not|don't|never) (?:cancel|return)(?: (?:it|this|the order|my order|my delivery|the delivery))?(?: please)?")
                ||s.matches("(?:please )?(?:(?:delivery|order|parcel) )?cancel mat (?:karo|karna)(?: please)?|ऑर्डर रद्द मत करें|ரத்து செய்ய வேண்டாம்"))
            return Topic.KEEP_ORDER;
        if(s.matches("(?:(?:hi|hello)(?: bhai)? )?(?:where (?:is|s) (?:my|the) (?:parcel|order|delivery)|when (?:will|does) (?:my|the) (?:parcel|order|delivery) (?:arrive|come)|(?:bhai )?(?:mera )?parcel kab (?:aayega|ayega|milega)|मेरा पार्सल कब आएगा|என் பார்சல் எப்போது வரும்)"))
            return Topic.STATUS;
        if(s.matches(".*(?:frustrat(?:ed|ing)|ridiculous|waiting for (?:days|three days|so long)|still waiting|bahut pareshan|इतना इंतज़ार|மிகவும் தாமதம்).*"))
            return Topic.FRUSTRATION;
        if(s.matches(".*(?:missed (?:my |the )?delivery|delivery miss ho gayi|डिलीवरी छूट गई|விநியோகத்தைத் தவறவிட்டேன்).*"))
            return Topic.MISSED;
        if(s.matches("(?:deliver(?: it)? |send(?: it)? |come )?later(?: please)?|baad mein(?: bhej dena)?|बाद में|பிறகு"))
            return Topic.AMBIGUOUS;
        if(s.matches("what(?: is|'s) (?:the )?capital of india|bharat ki rajdhani kya hai|भारत की राजधानी क्या है|இந்தியாவின் தலைநகர் என்ன"))
            return Topic.OFF_TOPIC;
        if(ARITHMETIC.matcher(Language.normalize(raw)).matches())return Topic.ARITHMETIC;
        return null;
    }

    static LocalDate requestedDay(String raw,SchedulingPolicy scheduling) {
        String text=NaturalConversation.phrase(raw).replaceFirst("[?？]+$","").strip();
        if(text.matches("^(?:actually|instead) .+"))text=text.replaceFirst("^(?:actually|instead) +","");
        var part=PARTIAL_DAY.matcher(text);
        String day=null;
        if(part.matches())day=part.group(1);
        else if(text.matches("(?:kal|कल) (?:delivery kar dena|deliver karo|भेज दीजिए)"))day="tomorrow";
        else if(text.matches("^(?:tomorrow nahi|not tomorrow|कल नहीं|நாளை இல்லை) (?:instead )?.+ (?:ko bhejna|instead|please)$")){
            var corrected=DAY.matcher(text.replaceFirst("^(?:tomorrow nahi|not tomorrow|कल नहीं|நாளை இல்லை) ",""));
            if(corrected.find()){day=corrected.group();if(corrected.find())return null;}
        }
        if(day==null)return null;
        day=switch(day){case "parso","परसों","நாளை மறுநாள்" -> "day after tomorrow";case "நாளை" -> "tomorrow";case "இன்று" -> "today";default -> day;};
        try{return scheduling.date(day);}catch(DateTimeParseException invalid){return null;}
    }

    static Language detectScript(String raw) {
        if(raw==null)return Language.UNKNOWN;
        if(raw.codePoints().anyMatch(c->Character.UnicodeScript.of(c)==Character.UnicodeScript.TAMIL))return Language.TA;
        if(raw.codePoints().anyMatch(c->Character.UnicodeScript.of(c)==Character.UnicodeScript.DEVANAGARI))return Language.HI;
        return Language.UNKNOWN;
    }

    static boolean referenceConfirmation(String raw) {
        return NaturalConversation.phrase(raw).matches("(?:okay |ok |yes |please )?(?:confirm it|go ahead|confirm that|do it)|pakka kar do|पुष्टि कर दीजिए|உறுதி செய்யுங்கள்");
    }

    static boolean windowOnly(String raw) {
        return Language.scheduleWords(raw).replaceAll("[.!?।]+$","").matches("morning|afternoon|evening");
    }

    static LocalDate sameWindowDay(String raw,SchedulingPolicy scheduling) {
        String text=NaturalConversation.phrase(raw);
        if(!text.matches("^(?:same time|same window|same slot|usi time|उसी समय|அதே நேரம்) (?:on |for )?.+"))return null;
        return requestedDay(text.replaceFirst("^(?:same time|same window|same slot|usi time|उसी समय|அதே நேரம்) (?:on |for )?",""),scheduling);
    }

    static String requestWindow(LocalDate date,Language l) {
        return l.text("For "+date+", would morning, afternoon or evening work for you?",
                date+" को सुबह, दोपहर या शाम में से कौन-सा समय ठीक रहेगा?",
                date+" ke liye subah, dopahar ya shaam — kaunsa time theek rahega?",
                date+" அன்று காலை, மதியம் அல்லது மாலை — எது உங்களுக்கு வசதியாக இருக்கும்?");
    }

    static String unavailableDay(Language l) {
        return l.text("That date isn’t available. Could you choose a day within the next three days, excluding Sunday?",
                "वह तारीख उपलब्ध नहीं है। अगले तीन दिनों में रविवार के अलावा कोई दिन ठीक रहेगा?",
                "Woh din available nahi hai. Agle teen dino mein Sunday chhodkar koi din theek rahega?",
                "அந்தத் தேதி கிடைக்கவில்லை. அடுத்த மூன்று நாட்களில் ஞாயிறு தவிர வேறு நாள் வசதியா?");
    }

    static String confirmPrompt(Language l) {
        return l.text("Please check the latest delivery details and use the confirmation button when they look right.",
                "कृपया नवीनतम डिलीवरी विवरण देखें। सही होने पर पुष्टि बटन दबाएँ।",
                "Latest delivery details check kar lijiye. Sahi hain to confirm button dabaiye.",
                "சமீபத்திய விநியோக விவரங்களைச் சரிபார்த்து, சரியாக இருந்தால் உறுதி பொத்தானை அழுத்துங்கள்.");
    }

    static boolean rememberable(Topic topic) {
        return topic==Topic.COD||topic==Topic.RTO||topic==Topic.IST;
    }

    static String followUp(Topic previous,Language l) {
        if(previous==Topic.COD)return l.text("With cash on delivery, you pay at the handover. You don’t need to prepay to use COD.",
                "कैश ऑन डिलीवरी में पार्सल लेते समय भुगतान करते हैं, पहले नहीं।",
                "COD mein parcel lete waqt payment hoti hai, pehle nahi.","COD முறையில் பார்சலைப் பெறும்போது பணம் செலுத்துவீர்கள்.");
        if(previous==Topic.RTO)return l.text("A return sends the parcel back to the sender instead of arranging another attempt.",
                "वापसी में पार्सल भेजने वाले के पास जाता है; फिर से डिलीवरी तय नहीं होती।",
                "Return mein parcel sender ke paas wapas jata hai; naya attempt book nahi hota.",
                "திருப்பி அனுப்பினால் அடுத்த விநியோக முயற்சிக்குப் பதிலாக பார்சல் அனுப்புநரிடம் செல்லும்.");
        if(previous==Topic.IST)return l.text("The dates and times here follow the clock in India.","यहाँ तारीख और समय भारत के समय के अनुसार हैं।",
                "Yahan dates aur slots India ke local time mein hain.","இங்குள்ள தேதி மற்றும் நேரம் இந்திய நேரப்படி உள்ளது.");
        return l.text("Which part would you like me to explain?","किस हिस्से को समझाऊँ?","Kaunsa part samjhaun?","எந்தப் பகுதியை விளக்க வேண்டும்?");
    }

    static String answer(Topic topic,String raw,Language l,SchedulingPolicy schedule,boolean awaitingWindow) {
        return switch(topic) {
            case GREETING -> l.text("Hi! What can I help you with today?","नमस्ते! मैं आपकी किस तरह मदद करूँ?","Hello! Bataiye, delivery mein kya help chahiye?","வணக்கம்! இன்று உங்களுக்கு எப்படி உதவலாம்?");
            case CHECK_IN -> l.text("I’m here and ready to help. Thanks for asking!","पूछने के लिए धन्यवाद! मैं मदद के लिए तैयार हूँ।","Poochhne ke liye shukriya! Main help ke liye yahin hoon.","கேட்டதற்கு நன்றி! உங்களுக்கு உதவத் தயாராக இருக்கிறேன்.");
            case IDENTITY -> l.text("I’m Dellivery’s automated assistant. I can explain a missed delivery and help with the options for your parcel. You can also ask for the support desk.",
                    "मैं Dellivery का स्वचालित सहायक हूँ। असफल डिलीवरी का कारण और आपके विकल्प समझा सकता हूँ। आप सहायता डेस्क से भी बात कर सकते हैं।",
                    "Main Dellivery ka automated assistant hoon. Missed delivery aur aapke options samjha sakta hoon. Support desk bhi maang sakte hain.",
                    "நான் Dellivery தானியங்கி உதவியாளர். தவறிய விநியோகத்தையும் உங்கள் விருப்பங்களையும் விளக்கலாம். உதவிக் குழுவைக் கேட்கவும் முடியும்.");
            case THANKS -> l.text("You’re welcome. I’m glad I could help.","आपका स्वागत है। मदद करके खुशी हुई।","Koi baat nahi, help karke achha laga.","பரவாயில்லை. உதவ முடிந்ததில் மகிழ்ச்சி.");
            case GOODBYE -> l.text("Take care!","फिर मिलेंगे!","Phir milenge. Apna khayal rakhiye!","நலமாக இருங்கள்!");
            case COD -> l.text("COD means cash on delivery: you pay when the parcel arrives rather than in advance.",
                    "COD का मतलब कैश ऑन डिलीवरी है। भुगतान पार्सल मिलने पर होता है।",
                    "COD ka matlab cash on delivery hai — parcel aane par payment karte hain.",
                    "COD என்றால் பொருள் வந்த பிறகு பணம் செலுத்துவது. முன்பே செலுத்தத் தேவையில்லை.");
            case RTO -> l.text("RTO means return to origin. The parcel is sent back to the sender.","RTO में पार्सल भेजने वाले के पास लौटता है।","RTO mein parcel sender ke paas wapas jata hai.","RTO என்றால் பார்சல் அனுப்புநரிடம் திரும்புவது.");
            case IST -> l.text("I use Indian Standard Time (UTC+05:30) for delivery dates and windows.","मैं डिलीवरी के लिए भारतीय मानक समय (UTC+05:30) इस्तेमाल करता हूँ।","Delivery ke dates aur slots Indian Standard Time (UTC+05:30) mein hain.","விநியோக நேரங்கள் இந்திய நேரப்படி (UTC+05:30) உள்ளன.");
            case CALENDAR -> calendar(raw,l,schedule);
            case STATUS -> l.text("I can help with this missed delivery. I don’t have a live arrival time. Would you like to choose another delivery window or ask the desk?",
                    "मैं इस असफल डिलीवरी में मदद कर सकता हूँ। मेरे पास पहुँचने का लाइव समय नहीं है। नया समय चुनेंगे या डेस्क से बात करेंगे?",
                    "Is missed delivery mein help kar sakta hoon. Live arrival time mere paas nahi hai. Naya slot chahiye ya support desk?",
                    "இந்தத் தவறிய விநியோகத்திற்கு உதவ முடியும். வருகை நேரம் நேரடியாகத் தெரியவில்லை. வேறு நேரம் வேண்டுமா அல்லது உதவிக் குழுவா?");
            case MISSED -> l.text("Sorry we missed you. Which day would work for another delivery attempt?",
                    "डिलीवरी छूट गई, खेद है। दोबारा कोशिश के लिए कौन-सा दिन ठीक रहेगा?",
                    "Delivery miss ho gayi, koi baat nahi. Agle attempt ke liye kaunsa din theek rahega?",
                    "விநியோகம் தவறியதற்கு வருந்துகிறேன். அடுத்த முயற்சிக்கு எந்த நாள் வசதியாக இருக்கும்?");
            case FRUSTRATION -> l.text("I’m sorry you’ve had to wait. I can help check your options for another delivery attempt, or put you in touch with the support desk.",
                    "इंतज़ार के लिए खेद है। मैं अगली डिलीवरी के विकल्प बता सकता हूँ या आपको सहायता डेस्क से जोड़ सकता हूँ।",
                    "Itna wait karna frustrating hai. Main agle delivery attempt ke options bata sakta hoon, ya support desk se jod sakta hoon.",
                    "காத்திருக்க வேண்டியதற்கு வருந்துகிறேன். அடுத்த விநியோக வாய்ப்புகளைச் சொல்லலாம் அல்லது உதவிக் குழுவுடன் இணைக்கலாம்.");
            case PRIVACY -> l.text("I can’t share the driver’s personal contact details. I can help with delivery options or connect you with the desk.",
                    "मैं ड्राइवर की निजी संपर्क जानकारी साझा नहीं कर सकता। डिलीवरी विकल्प या सहायता डेस्क में मदद कर सकता हूँ।",
                    "Driver ki personal contact details share nahi kar sakta. Delivery options ya desk mein help kar sakta hoon.",
                    "ஓட்டுநரின் தனிப்பட்ட தொடர்பு விவரங்களைப் பகிர முடியாது. விநியோக விருப்பங்கள் அல்லது உதவிக் குழுவுடன் உதவலாம்.");
            case KEEP_ORDER -> l.text("Understood. I haven’t requested a cancellation for this message.","समझ गया। इस संदेश से रद्द करने का अनुरोध नहीं भेजा गया है।","Samajh gaya. Is message se cancellation request nahi bheji hai.","புரிந்தது. இந்தச் செய்தியால் ரத்து கோரிக்கை அனுப்பப்படவில்லை.");
            case AMBIGUOUS -> awaitingWindow
                    ? l.text("Would afternoon or evening suit you better?","दोपहर या शाम में से क्या बेहतर रहेगा?","Dopahar ya shaam mein se kya behtar rahega?","மதியம் அல்லது மாலையில் எது வசதியாக இருக்கும்?")
                    : l.text("Which day works for you? We can choose a window after that.","कौन-सा दिन ठीक रहेगा? फिर समय चुन सकते हैं।","Kaunsa din theek rahega? Uske baad slot choose kar lenge.","எந்த நாள் வசதியாக இருக்கும்? அதன் பிறகு நேரத்தைத் தேர்ந்தெடுக்கலாம்.");
            case OFF_TOPIC -> l.text("New Delhi is the capital of India. If you need help with your parcel, I’m here.",
                    "भारत की राजधानी नई दिल्ली है। पार्सल से जुड़ी मदद चाहिए तो बताइए।",
                    "India ki capital New Delhi hai. Parcel mein help chahiye to bataiye.",
                    "இந்தியாவின் தலைநகர் புது தில்லி. உங்கள் பார்சல் பற்றி உதவி வேண்டுமானால் சொல்லுங்கள்.");
            case ARITHMETIC -> {
                var match=ARITHMETIC.matcher(Language.normalize(raw));
                if(!match.matches())throw new IllegalArgumentException("Invalid arithmetic question");
                int a=Integer.parseInt(match.group(1)),b=Integer.parseInt(match.group(3));
                String operator=match.group(2);
                int result=switch(operator){case "+" -> a+b;case "*","×" -> a*b;default -> a-b;};
                yield a+" "+operator+" "+b+" = "+result+".";
            }
            case FOLLOW_UP -> followUp(null,l);
        };
    }

    private static String calendar(String raw,Language l,SchedulingPolicy schedule) {
        String text=Language.normalize(raw);
        int days=text.contains("day after tomorrow")?2:
                Pattern.compile("tomorrow|\\bkal\\b|कल|நாளை",Pattern.CASE_INSENSITIVE).matcher(text).find()?1:0;
        String date=schedule.today().plusDays(days).toString();
        return l.text("In India, that’s "+date+".","भारत में यह तारीख "+date+" है।",
                "India mein woh date "+date+" hai.","இந்திய நேரப்படி அந்தத் தேதி "+date+".");
    }
}
