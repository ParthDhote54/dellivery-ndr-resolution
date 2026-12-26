package com.dellivery.reschedule;

import java.util.Locale;
import java.util.Map;

enum Language {
    EN, HI, HINGLISH, TA, UNKNOWN;

    static String normalize(String input) {
        if (input == null || input.length()>500) return "";
        StringBuilder normalized = new StringBuilder();
        input.strip().toLowerCase(Locale.ROOT).codePoints().forEach(c -> {
            int digit = Character.digit(c,10);
            normalized.appendCodePoint(digit>=0?'0'+digit:c=='’'?'\'':c);
        });
        return normalized.toString();
    }

    static boolean withdrawal(String input) {
        if(normalize(input).matches("^stop\\s*[.!।,;].*"))return true;
        String s=normalize(input).replaceAll("[.!।,;]+", " ").strip().replaceAll("\\s+"," ");
        return java.util.Set.of("stop","unsubscribe","do not contact me","बंद करो","संपर्क मत करो",
                "मैसेज मत करो","message mat karo","baat mat karo","தொடர்பு கொள்ள வேண்டாம்","நிறுத்து",
                "செய்தி அனுப்ப வேண்டாம்","baat band karo","message band karo","msg band karo","call band karo",
                "stop karo","stop baat band karo","stop message band karo","stop msg band karo","stop call band karo")
                .contains(s) || s.matches("(?:please )?(?:stop|do not keep|don't keep) (?:contacting|messaging|calling|sending messages to) me(?: please)?")
                || s.matches("(?:please )?stop (?:messages|calls|sms|whatsapp)(?: please)?")
                || s.matches("stop (?:baat|contact|message|messages|msg|msgs|text|texts|sms|call|calls|whatsapp|bhejna|bhejo|ab) band karo(?: please)?");
    }

    static String scheduleWords(String input) {
        String s=normalize(input).replace(" · "," ");
        for(String prefix:java.util.List.of("पुष्टि करें ","உறுதி செய்யவும் ","pakka karein ")){
            if(s.startsWith(prefix)){s="confirm "+s.substring(prefix.length());break;}
        }
        for (var entry: Map.ofEntries(
                Map.entry("सुबह","morning"), Map.entry("दोपहर","afternoon"), Map.entry("शाम","evening"),
                Map.entry("காலை","morning"), Map.entry("மதியம்","afternoon"), Map.entry("மாலை","evening"),
                Map.entry("subah","morning"), Map.entry("dopahar","afternoon"), Map.entry("shaam","evening"),
                Map.entry("आज","today"), Map.entry("இன்று","today"),
                Map.entry("நாளை","tomorrow"), Map.entry("aaj","today"), Map.entry("पुष्टि","confirm"),
                Map.entry("உறுதி","confirm"), Map.entry("pakka","confirm")).entrySet()) {
            // Token substitution is confined to complete recognized scheduling words.
            String[] words=s.split(" ");
            for (int i=0;i<words.length;i++) if(words[i].equals(entry.getKey())) words[i]=entry.getValue();
            s=String.join(" ",words).trim().replaceAll(" +"," ");
        }
        return s;
    }

    String opening(String reason) {
        if(this==UNKNOWN) return "Select language / भाषा चुनें / மொழியைத் தேர்ந்தெடுக்கவும்: English, हिन्दी, Hinglish, தமிழ்.";
        return switch(reason) {
            case "ADDRESS_ISSUE" -> text("Please confirm your corrected address: house/line, landmark, city and six-digit PIN.",
                    "सही पता बताएं: मकान, पहचान-चिह्न, शहर और छह अंकों का पिन।",
                    "Sahi address dein: house, landmark, city aur 6-digit PIN.",
                    "சரியான முகவரியை தெரிவிக்கவும்: வீடு, அடையாளம், நகரம் மற்றும் ஆறு இலக்க PIN.");
            case "COD_NOT_READY" -> text("Would you like to pay online instead, or choose a later delivery date?",
                    "क्या आप ऑनलाइन भुगतान करना चाहेंगे या दूसरी डिलीवरी तारीख चुनेंगे?",
                    "Online pay karna hai ya delivery ki nayi date chahiye?",
                    "இணையவழி பணம் செலுத்த விரும்புகிறீர்களா அல்லது வேறு விநியோக தேதி வேண்டுமா?");
            case "CUSTOMER_REFUSED" -> text("Do you recognize this order? If you do not want it, you can confirm a return.",
                    "क्या आप इस ऑर्डर को पहचानते हैं? नहीं चाहिए तो वापसी की पुष्टि कर सकते हैं।",
                    "Order pehchante hain? Nahi chahiye to return confirm kar sakte hain.",
                    "இந்த ஆர்டரை அடையாளம் காண்கிறீர்களா? வேண்டாமென்றால் திருப்பி அனுப்ப உறுதி செய்யலாம்.");
            default -> text("Choose an available day and delivery window.",
                    "डिलीवरी के लिए उपलब्ध तारीख और समय चुनें।",
                    "Delivery ki available date aur time chunen.",
                    "விநியோகத்திற்கு ஏற்ற தேதி மற்றும் நேரத்தைத் தேர்ந்தெடுக்கவும்.");
        };
    }

    String prepaidUnavailable(boolean canReschedule) {
        return text("Online payment is unavailable for this delivery.", "इस डिलीवरी के लिए ऑनलाइन भुगतान उपलब्ध नहीं है।",
                "Is delivery ke liye online payment available nahi hai.", "இந்த விநியோகத்திற்கு இணையவழி பணம் செலுத்தும் வசதி இல்லை.")
                + " " + (canReschedule ? opening("FUTURE_DELIVERY_REQUESTED")
                : text("You can ask to speak with the support desk.", "आप सहायता डेस्क से बात करने को कह सकते हैं।",
                        "Aap support desk se baat karne ko keh sakte hain.", "உதவிக் குழுவுடன் பேசுமாறு கேட்கலாம்."));
    }

    String windowLabel(SchedulingPolicy.Slot slot) {
        return switch(slot) {
            case MORNING -> text("morning","सुबह","subah","காலை");
            case AFTERNOON -> text("afternoon","दोपहर","dopahar","மதியம்");
            case EVENING -> text("evening","शाम","shaam","மாலை");
        };
    }

    String recap(ActionChoice choice, int revision, boolean revealAddress) {
        if (choice.kind()==ActionChoice.Kind.REATTEMPT) {
            String window=windowLabel(choice.schedule().slot());
            if(this==EN) return choice.schedule().recap(revision);
            return text("Confirm","पुष्टि करें","Pakka karein","உறுதி செய்யவும்")+" "+revision+" · "+choice.schedule().date()+" · "+window;
        }
        String value=switch(choice.kind()) {
            case ADDRESS -> {
                if (!revealAddress) yield text("Protected address","सुरक्षित पता","Protected address","பாதுகாக்கப்பட்ட முகவரி");
                var a=choice.address();
                yield a.line1()+" · "+a.landmark()+" · "+a.city()+" · "+a.pincode();
            }
            case PREPAID -> text("switch to prepaid (payment remains pending)","ऑनलाइन भुगतान मोड (भुगतान बाकी)","Prepaid mode (payment baaki)","முன்பணம் செலுத்தும் முறை (பணம் செலுத்தப்படவில்லை)");
            case RTO -> text("return the shipment to the sender","पार्सल वापस भेजें","Parcel sender ko return karein","பொருளை அனுப்புநரிடம் திருப்பி அனுப்பவும்");
            default -> "";
        };
        return text("Confirm","पुष्टि करें","Pakka karein","உறுதி செய்யவும்")+" "+revision+" · "+value
                +"\n"+text("To agree, send: ","सहमति के लिए भेजें: ","Confirm karne ke liye bhejein: ","ஒப்புக்கொள்ள அனுப்பவும்: ")
                +choice.command(revision);
    }

    String customerRecap(ActionChoice choice, boolean revealAddress) {
        if(choice.kind()==ActionChoice.Kind.REATTEMPT){
            var slot=windowLabel(choice.schedule().slot());
            var date=choice.schedule().date();
            return text("Please confirm: "+date+" in the "+slot+".",
                    "कृपया पुष्टि करें: "+date+", "+slot+"।",
                    "Confirm kar dijiye: "+date+", "+slot+".",
                    "உறுதி செய்யுங்கள்: "+date+", "+slot+".");
        }
        if(choice.kind()==ActionChoice.Kind.ADDRESS&&revealAddress){
            var a=choice.address();
            String address=String.join(", ",a.line1(),a.landmark(),a.city(),a.pincode());
            return text("Is this the correct address? ","क्या यह पता ठीक है? ","Kya yeh address sahi hai? ","இந்த முகவரி சரியா? ")+address;
        }
        return switch(choice.kind()){
            case ADDRESS -> text("Please review the corrected address.","कृपया नया पता देखें।","Naya address check kar lijiye.","திருத்திய முகவரியைச் சரிபார்க்கவும்.");
            case PREPAID -> text("Switch this order to prepaid? Payment will still be pending.",
                    "इस ऑर्डर को प्रीपेड करें? भुगतान अभी बाकी रहेगा।","Prepaid par switch karein? Payment abhi pending rahegi.",
                    "முன்பண முறைக்கு மாற்றலாமா? பணம் செலுத்துவது இன்னும் நிலுவையில் இருக்கும்.");
            case RTO -> text("Should we send the parcel back to the sender?","पार्सल भेजने वाले के पास लौटा दें?",
                    "Parcel sender ko wapas bhej dein?","பார்சலை அனுப்புநருக்குத் திருப்பி அனுப்பலாமா?");
            default -> throw new IllegalArgumentException("No customer recap for this action");
        };
    }

    String verified(ActionChoice.Kind kind) {
        return switch(kind) {
            case REATTEMPT -> text("Your confirmed delivery window was recorded.","आपका पुष्टि किया हुआ डिलीवरी समय दर्ज हो गया।","Aapka confirmed delivery time record ho gaya.","உறுதி செய்த விநியோக நேரம் பதிவு செய்யப்பட்டது.");
            case ADDRESS -> text("Your confirmed address correction was recorded.","आपके पते का सुधार दर्ज हो गया।","Aapka address correction record ho gaya.","உங்கள் முகவரி திருத்தம் பதிவு செய்யப்பட்டது.");
            case PREPAID -> text("Payment mode was changed to prepaid. Payment itself is unverified.","भुगतान मोड प्रीपेड हो गया। भुगतान की पुष्टि बाकी है।","Payment mode prepaid ho gaya. Payment confirm nahi hai.","பணம் செலுத்தும் முறை முன்பணமாக மாற்றப்பட்டது. பணம் செலுத்தியது உறுதியாகவில்லை.");
            case RTO -> text("Your confirmed return instruction was recorded.","आपका पुष्टि किया हुआ वापसी निर्देश दर्ज हो गया।","Aapka confirmed return instruction record ho gaya.","நீங்கள் உறுதி செய்த திருப்பி அனுப்பும் அறிவுறுத்தல் பதிவு செய்யப்பட்டது.");
            default -> "";
        };
    }

    String text(String en,String hi,String hinglish,String ta) {
        return switch(this){case EN, UNKNOWN->en; case HI->hi; case HINGLISH->hinglish; case TA->ta;};
    }
}
