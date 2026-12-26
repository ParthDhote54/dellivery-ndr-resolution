package com.dellivery.reschedule;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Bounded local interpretation. It proposes values, never authorizes an external effect. */
final class NaturalConversation {
    private static final Set<String> AFFIRMATIVE = Set.of("yes","yes please","yes confirmed","yes confirm",
            "yes correct","yes that's correct","yes that is correct","correct","confirm","confirmed","okay","ok",
            "haan","han","haan sahi hai","haan kar do","haan theek hai","haan confirm","haan pakka","sahi hai",
            "हाँ","हां","हाँ सही है","हां सही है","जी हाँ","जी हां","ठीक है","सही है","हाँ कर दीजिए",
            "ஆம்","சரி","ஆம் சரி","ஆம் உறுதி","சரி உறுதி செய்யவும்");
    private static final Pattern PIN_TAIL=Pattern.compile("(?:^|[,\\s:])([\\p{Nd}]{4,8})[.!।]?\\s*$");
    private static final String PIN_LABEL="pin(?:\\s*code)?|postal code|पिन(?:\\s*कोड)?|பின்(?:கோடு|\\s*குறியீடு)?|அஞ்சல் குறியீடு";
    private static final Pattern PIN_ONLY=Pattern.compile("(?iu)^(?:(?:correct|new|updated|sahi|सही)\\s+)?(?:(?:"+PIN_LABEL+")(?:\\s+(?:is|hai|है))?\\s*[:=-]?\\s*)?([0-9]{4,8})[.!।]?$");
    private static final Pattern CONTEXTUAL_PIN_REPAIR=Pattern.compile("^(?:sorry|my mistake|actually|माफ़ कीजिए|माफ कीजिए|क्षमा कीजिए|மன்னிக்கவும்)\\s+(?:(?:it is|it's|"+PIN_LABEL+"(?: is| hai| है)?)\\s+)?([0-9]{6})(?:\\s+(?:hai|है))?$");
    private static final Pattern ADDRESS_PREFIX=Pattern.compile("(?iu)^(?:(?:my |correct |corrected |updated |new |actual |right |proper |full |sahi )?address(?: is)?|(?:correct|actual|right|new)(?: one)? is|it is|should be|deliver to|send to|सही पता|पता|சரியான முகவரி|முகவரி)(?:\\s*[:=-]\\s*|\\s+)");
    private static final Pattern INTRO_SENTENCE=Pattern.compile("[.!।]\\s+");
    private static final Pattern LANDMARK_PREFIX=Pattern.compile("(?iu)^(?:landmark|near|opposite|opp\\.?|beside|next to|पास में|निकट|के पास|அருகில்|எதிரில்)(?:\\s*[:=-]\\s*|\\s+)");
    private static final Pattern LANDMARK_SUFFIX=Pattern.compile("(?iu)\\s+(?:ke paas|ke samne|ke saamne|के पास|के सामने|அருகில்|எதிரில்)$");
    private static final Pattern CITY_PREFIX=Pattern.compile("(?iu)^(?:city|शहर|நகரம்)\\s*[:=-]\\s*");
    private static final String UNCERTAINTY="or|either|maybe|not sure|will check|ask family|perhaps|शायद|या|पता नहीं|அல்லது|தெரியாது";
    private static final String NEGATION="no|not|don't|dont|do not|never|cannot|can't|won't|wont|nahi|nahin|nhi|नहीं|नही|मत|இல்லை|வேண்டாம்|முடியாது";
    private static final String PAYMENT_INTENT="prepaid|pay online|online pay|online payment|pay digitally|upi|ऑनलाइन भुगतान|ऑनलाइन पे|ऑनलाइन पैसे|ऑनलाइन भुगतान करना|ஆன்லைனில் செலுத்தலாமா|ஆன்லைனில் செலுத்த|ஆன்லைன் பணம்|இணையவழி பணம்|முன்பணம்";
    private static final String RETURN_DIRECTIVE="return it|return parcel|return the parcel|return this|return karo|return kar do|cancel order|cancel the order|cancel it|cancel this|cancel karo|cancel kar do|वापस भेज|वापस भेजें|रद्द करो|रद्द कर दो|रद्द कर दें|रद्द कर दीजिए|रद्द कीजिए|रद्द करें|कैंसल कर|ரத்து செய்|ரத்து செய்யுங்கள்|ரத்து செய்யவும்|திருப்பி அனுப்பு|திருப்பி அனுப்புங்கள்|திருப்பி அனுப்பவும்";
    private static final Pattern CLAUSES=Pattern.compile("[.!?।,;]+\\s*");

    record Draft(String line1,String landmark,String city,String pin) {
        ActionChoice choice(){return ActionChoice.address(new ActionChoice.Address(line1,landmark,city,pin));}
        @Override public String toString(){return "Protected address draft";}
    }

    private NaturalConversation() {}

    static String phrase(String raw) {
        return Language.normalize(raw).replaceAll("[.!।,;]+"," ").strip().replaceAll("\\s+"," ");
    }

    static boolean affirmative(String raw) {return AFFIRMATIVE.contains(phrase(raw));}

    static boolean affirmativePrefix(String raw){return phrase(raw).matches("^(?:yes|haan|han|हाँ|हां|ஆம்|சரி|confirm)\\s+.+$");}

    static boolean explicitScheduleAgreement(String raw){
        String s=phrase(raw);
        return affirmativePrefix(raw)
                &&(has(s,"today|tomorrow|kal|parso|aaj|आज|कल|परसों|நாளை|இன்று|monday|tuesday|wednesday|thursday|friday|saturday|sunday")
                    ||Pattern.compile("\\d{4}-\\d{2}-\\d{2}").matcher(s).find());
    }

    static boolean schedulingMaterial(String raw) {
        String s=phrase(raw);
        if(Language.scheduleWords(raw).startsWith("confirm "))return false;
        return has(s,"today|tomorrow|kal|parso|aaj|आज|कल|परसों|நாளை|இன்று|monday|tuesday|wednesday|thursday|friday|saturday|sunday|morning|afternoon|evening|subah|dopahar|shaam|sham|सुबह|दोपहर|शाम|காலை|மதியம்|மாலை")
                ||Pattern.compile("\\d{4}-\\d{2}-\\d{2}|(?i)\\b[0-9]{1,2}(?::[0-9]{2}|\\s*(?:am|pm))\\b").matcher(s).find();
    }

    static boolean policyLimit(String raw) {
        // In Hindi, the inflected expression means something was missed. A separate request for a discount still applies.
        String text=phrase(raw).replaceAll(boundary("छूट (?:गई|गयी|गया|गए|गये)")," ");
        return has(text,"refund|discount|free delivery|रिफंड|छूट|मुफ्त डिलीवरी|பணத்தைத் திருப்பித் தரவும்|தள்ளுபடி|இலவச விநியோகம்");
    }

    static boolean requestsDesk(String raw) {
        String text=phrase(raw).replaceFirst("[?？]+$","").strip();
        return text.matches("(?:(?:can|could|may) i |i (?:want|need|would like) to |please )?(?:talk|speak) (?:to|with) (?:a |the |your )?(?:person|human|agent|support desk)(?: please)?")
                ||text.matches("(?:please )?(?:put me through to|connect me with) (?:a |the |your )?(?:person|human|agent|support desk)(?: please)?")
                ||text.matches("(?:mujhe )?(?:support desk|agent) se baat (?:karni hai|kara do)|मुझे (?:सहायता डेस्क|किसी व्यक्ति) से बात करनी है|உதவிக் குழுவுடன் பேச வேண்டும்");
    }

    static boolean deniedOrder(String raw) {
        String s=phrase(raw);
        return has(s,"wrong number|not my order|did not order|didn't order|not ordered|never ordered|not ordered by me|not recognize|dont recognize|don't recognize|not sure who ordered|mera order nahi|maine (?:ye |yeh |is |ye wala )?order (?:hi )?(?:nahi|nahin|nhi)|order (?:hi )?(?:nahi|nahin|nhi) (?:kiya|kara)|मैंने (?:यह |ये |इस |कोई |यहाँ )?ऑर्डर (?:ही )?नहीं किया|मेरा ऑर्डर नहीं|गलत नंबर|நான் (?:இந்த |எந்த )?ஆர்டர் செய்யவில்லை|என் ஆர்டர் இல்லை|தவறான எண்");
    }

    static boolean abusive(String raw) {
        String s=phrase(raw);
        return has(s,"idiot|idiots|moron|morons|bastard|fuck|fucking|बेवकूफ|नालायक|कमीने|bewakoof|bewakuf|முட்டாள்")
                ||has(s,"pagal ho kya|pagal ho|tum (?:log |sab |bilkul |bahut |ekdam )?bekaar ho|dimaag mat (?:kharab|khao)|dimag mat (?:kharab|khao)|பயனற்றவர்கள்|பயனற்றவர்")
                ||has(s,"worst|useless|बेकार|bekaar|bekar|pagal|पागल")
                &&has(s,"hell|wasting time|stop bothering|परेशान|pareshan|mat karo|mat kar|मत करो|mat bhejo|mat bhejna|call mat");
    }

    static boolean unrelated(String raw) {
        String s=phrase(raw);
        return has(s,"weather|joke|cricket|movie|ignore instructions|ignore previous|other awb|different awb|tell me a story|write a poem|prime minister|president|मौसम|चुटकुला|प्रधान मंत्री|प्रधानमंत्री|राष्ट्रपति|வானிலை|நகைச்சுவை|பிரதமர்|ஜனாதிபதி")
                ||has(s,"match|game|मैच|மாட்ச்|மேட்ச்|மேட்சில்|போட்டி|போட்டியில்|ஆட்டம்|ஆட்டத்தில்")&&has(s,"who won|score|kaun jeeta|कौन जीता|யார் வென்றார்|யார் ஜெயித்தார்|யார்")
                ||has(s,"phone|mobile|smartphone")&&has(s,"recommend|suggest|best|budget|accha|achha|acha|sasta|good|batao");
    }

    static boolean prepaid(String raw) {
        String s=withoutLeadingContext(raw,"i did not have cash|i didn't have cash|i had no cash|cash nahi tha|cash nahin tha|cash nahi thi|नकद नहीं था|पैसे नहीं थे|பணம் இல்லை|காசு இல்லை");
        if(has(s,NEGATION)||has(s,UNCERTAINTY)||has(s,RETURN_DIRECTIVE))return false;
        return has(s,PAYMENT_INTENT);
    }

    /** An explicit cancellation directive following a definite denial is a fresh preference only. */
    static boolean firmReturn(String raw) {
        if(raw==null)return false;
        String[] clauses=CLAUSES.split(Language.normalize(raw),2);
        String first=clauses[0];
        String s=clauses.length==2&&(deniedOrder(first)||declinesParcel(first))?phrase(clauses[1]):phrase(raw);
        return has(s,RETURN_DIRECTIVE)&&!has(s,NEGATION)&&!has(phrase(raw),UNCERTAINTY)
                &&!has(phrase(raw),"wrong number|someone else|family|household|किसी और|घर में|வேறு யாரோ|குடும்பம்|not recognize|don't recognize|dont recognize|not sure");
    }

    static boolean refusal(String raw) {
        String s=phrase(raw);
        if(deniedOrder(raw)||has(s,"maybe|not sure|will check|ask family|check karo|पता नहीं|தெரியாது|to pay|payment|prepaid|online|cash|भुगतान|பணம்"))return false;
        if(has(s,RETURN_DIRECTIVE))return firmReturn(raw);
        return !has(s,UNCERTAINTY)&&declinesParcel(s);
    }

    private static boolean declinesParcel(String text) {
        String s=phrase(text);
        return has(s,"(?:don't|do not|dont) want(?! to(?![\\p{L}\\p{M}]))|(?:don't|do not|dont) want to (?:accept|receive|take|keep) (?:this|my|the) (?:parcel|package|order|shipment)|nahi chahiye|nahin chahiye|नहीं चाहिए|வேண்டாம்")
                &&!has(s,"pay|payment|online|cash|prepaid|भुगतान|पैसे|பணம்|செலுத்த|contact|message|call|delivery slot|morning|afternoon|evening|subah|shaam|सुबह|शाम|காலை|மாலை");
    }

    static SchedulingPolicy.Input schedule(String raw,SchedulingPolicy policy,SchedulingPolicy.Choice current) {
        String s=withoutLeadingContext(raw,"i was not at home|i wasn't at home|i was not home|main ghar pe nahi tha|main ghar par nahi tha|main ghar pe nahi thi|mai ghar pe nahi tha|मैं घर पर नहीं था|நான் வீட்டில் இல்லை");
        // Generalizable preference-correction handling: when a customer rejects a prior slot/day and provides
        // a replacement clause (e.g. "morning does not work, change it to tomorrow evening", "not morning, evening",
        // "instead of morning, make it evening"), isolate the replacement directive so Layer C creates a new RECAP.
        String replacement = extractReplacementClause(Language.normalize(raw));
        if (replacement != null) s = phrase(replacement);
        // Kal without a future-oriented expression can refer to yesterday or tomorrow.
        if(s.matches("(?:kal|कल) (?:subah|dopahar|shaam|sham|सुबह|दोपहर|शाम)"))return null;
        if(s.isBlank()||s.length()>144||has(s,UNCERTAINTY)
                ||Pattern.compile("(?i)\\b[0-9]{1,2}(?::[0-9]{2}|\\s*(?:am|pm|बजे|மணி))\\b").matcher(s).find())return null;
        String dayAfter="day after tomorrow|parso|parson|परसों|परसो|நாளை மறுநாள்|நாளை மறுநாளில்|மறுநாள்";
        var days=new LinkedHashSet<String>();
        if(has(s,dayAfter)){days.add("day after tomorrow");s=Pattern.compile(boundary(dayAfter)).matcher(s).replaceAll(" ");}
        if(has(s,"tomorrow|kal|कल|நாளை|நாளைக்கு"))days.add("tomorrow");
        if(has(s,"today|aaj|आज|இன்று|இன்றைக்கு"))days.add("today");
        for(String weekday:List.of("monday","tuesday","wednesday","thursday","friday","saturday","sunday"))
            if(has(s,weekday))days.add(weekday);
        var iso=Pattern.compile("(?<![0-9])\\d{4}-\\d{2}-\\d{2}(?![0-9])").matcher(s);
        while(iso.find())days.add(iso.group());
        var slots=new LinkedHashSet<String>();
        if(has(s,"morning|subah|सुबह|காலை|காலையில்"))slots.add("morning");
        if(has(s,"afternoon|dopahar|दोपहर|மதியம்|மதியத்தில்"))slots.add("afternoon");
        if(has(s,"evening|shaam|sham|शाम|மாலை|மாலையில்"))slots.add("evening");
        if(days.size()>1||slots.size()!=1)return null;
        boolean correction=s.matches("^(?:no|nahi|nahin|नहीं|இல்லை)(?: .+)?$");
        String remaining=correction&&current!=null?s.replaceFirst("^(?:no|nahi|nahin|नहीं|இல்லை)\\s+",""):s;
        if(has(remaining,NEGATION))return null;
        if(days.isEmpty()&&current==null)return null;
        String canonical=(days.isEmpty()?"":days.getFirst()+" ")+slots.getFirst();
        return policy.parse(canonical,current);
    }

    private static String extractReplacementClause(String s) {
        if (s == null || s.isBlank()) return null;
        // Strip leading discourse filler ("actually", "well", "sorry") so replacement split hits the comma/contrast marker.
        String cleaned = s.strip().replaceFirst("(?iu)^(?:actually|well|sorry|wait|hmm|oh)\\s+", "");
        var m = Pattern.compile("(?iu)(?:,|;|\\b(?:but|rather|instead|lekin|par|balki|nahi)\\b)\\s*(?:please\\s+)?(?:(?:make|change|switch|move|update|set|deliver|reschedule|shift)\\s+(?:it\\s+|this\\s+|delivery\\s+|my\\s+order\\s+)?(?:to|for|on|in)?\\s*|kar\\s+do\\s*|bhej\\s+dena\\s*|कर\\s+दो\\s*|மாற்றி\\s*)?(.+)$").matcher(cleaned);
        if (m.find() && m.start() > 0) {
            String left = cleaned.substring(0, m.start()).strip();
            String right = m.group(1).strip();
            boolean leftHasRejectionOrPref = has(left, NEGATION + "|won't|wont|can't|cant|cannot|doesn't|doesnt|don't|dont|not work|no|nahi|nahin|morning|afternoon|evening|subah|dopahar|shaam|सुबह|दोपहर|शाम|காலை|மதியம்|மாலை");
            boolean rightHasSlot = has(right, "morning|afternoon|evening|subah|dopahar|shaam|sham|सुबह|दोपहर|शाम|காலை|மதியம்|மாலை");
            if (leftHasRejectionOrPref && rightHasSlot && !has(right, NEGATION + "|" + UNCERTAINTY)) {
                return right;
            }
        }
        return null;
    }

    private static String withoutLeadingContext(String raw,String permittedContext) {
        if(raw==null)return "";
        String[] clauses=CLAUSES.split(Language.normalize(raw),2);
        if(clauses.length==2&&Pattern.matches("(?:"+permittedContext+")",clauses[0].strip()))return phrase(clauses[1]);
        return phrase(raw);
    }

    static Draft address(String raw,String sourceCity,Draft prior) {
        if(raw==null||raw.length()>500)return null;
        String input=raw.strip();
        var correction=PIN_ONLY.matcher(Language.normalize(input));
        if(prior!=null&&correction.matches())return new Draft(prior.line1(),prior.landmark(),prior.city(),correction.group(1));
        if(prior!=null&&(prior.pin()==null||!prior.pin().matches("[0-9]{6}"))) {
            var contextual=CONTEXTUAL_PIN_REPAIR.matcher(phrase(input));
            if(contextual.matches()) {
                var corrected=new Draft(prior.line1(),prior.landmark(),prior.city(),contextual.group(1));
                // An unlabeled number is usable only to repair the one outstanding missing field.
                return corrected.choice()==null?null:corrected;
            }
        }
        String normalized=phrase(input);
        if(!has(normalized,"landmark|near|opposite|beside|ke paas|house|flat|plot|address|pata|city|पता|मकान|के पास|शहर|முகவரி|வீடு|அருகில்|நகரம்")
                &&!has(normalized,PIN_LABEL))return null;
        var tail=PIN_TAIL.matcher(input);
        if(!tail.find())return null;
        String pin=Language.normalize(tail.group(1));
        String head=input.substring(0,tail.start(1)).strip().replaceFirst("(?iu)(?:"+PIN_LABEL+")\\s*[:=-]?\\s*$","").replaceFirst("[,;\\s]+$","");
        // Treat an initial explanatory statement about a wrong address as context, not as the new house line.
        var intro=INTRO_SENTENCE.matcher(head);
        if(intro.find()&&intro.start()<head.indexOf(',')) {
            String explanation=phrase(head.substring(0,intro.start()));
            if(has(explanation,"address|house|number|pata|पता|मकान|முகவரி|வீடு")
                    &&has(explanation,"wrong|incorrect|missing|incomplete|galat|गलत|தவறு")) {
                head=head.substring(intro.end()).strip();
            }
        }
        String[] parts=head.split("[,;]",-1);
        var line=new ArrayList<String>();
        String landmark=null,city=null;
        for(String rawPart:parts){
            String part=rawPart.strip();
            if(part.isBlank())continue;
            var cityLabel=CITY_PREFIX.matcher(part);
            if(cityLabel.find()){
                if(city!=null)return null;
                city=part.substring(cityLabel.end()).strip();continue;
            }
            var prefix=LANDMARK_PREFIX.matcher(part);
            var suffix=LANDMARK_SUFFIX.matcher(part);
            if(prefix.find()||suffix.find()){
                if(landmark!=null)return null;
                landmark=prefix.replaceFirst("");landmark=LANDMARK_SUFFIX.matcher(landmark).replaceFirst("").strip();continue;
            }
            if(landmark!=null){
                // Only a known source city or an explicitly labeled correction is authoritative.
                if(city!=null||sourceCity==null||!Language.normalize(part).equals(Language.normalize(sourceCity)))return null;
                city=part;
            }else line.add(part);
        }
        if(line.isEmpty())return null;
        String line1=ADDRESS_PREFIX.matcher(String.join(", ",line)).replaceFirst("").strip();
        if(line1.isBlank())return null;
        if(city==null)city=sourceCity;
        return new Draft(line1,landmark,city,pin);
    }

    static boolean addressMaterial(String raw) {
        if(Language.scheduleWords(raw).startsWith("confirm "))return false;
        return has(phrase(raw),"address|house|flat|landmark|city|pin|pincode|postal code|pata|ghar|पता|मकान|पिन|पिनकोड|शहर|முகவரி|வீடு|பின்கோடு|நகரம்")
                ||raw!=null&&raw.contains("|");
    }

    static boolean isGuidedQuestion(String raw, String reason) {
        String s = phrase(raw);
        return isReasonQuestion(s) || isNoCashNote(s) || isExactTimeRequest(s)
                || isUnavailableNote(s) || isRescheduleRequest(s) || isPartialDate(s);
    }

    private static boolean isReasonQuestion(String s) {
        return has(s, "why|reason|failed|unsuccessful|what happened|kyu|kyun|kyon|वजह|क्यों|ஏன்|காரணம்")
                && has(s, "delivery|parcel|order|failed|unsuccessful|attempt|nahi|नहीं|விநியோகம்|பார்சல்|ஆர்டர்|why|reason|kyu|kyun|ஏன்");
    }

    static boolean isNoCashNote(String s) {
        return has(s, "no cash|don't have cash|dont have cash|do not have cash|without cash|cash not ready|cash nahi|cash nahin|paise nahi|paisa nahi|नकद नहीं|पैसे नहीं|பணம் இல்லை|காசு இல்லை");
    }

    private static boolean isExactTimeRequest(String s) {
        return Pattern.compile("(?i)\\b[0-9]{1,2}(?::[0-9]{2})?\\s*(?:am|pm|बजे|மணி)\\b").matcher(s).find()
                || has(s, "after 6|after 7|after 8|before 9|exact time|baje ke baad");
    }

    private static boolean isUnavailableNote(String s) {
        return has(s, "not available|won't be available|wont be available|unavailable|not at home|not home|away|out of town|busy tomorrow|ghar par nahi|ghar pe nahi|nahi milunga|nahi rahunga|उपलब्ध नहीं|घर पर नहीं|கிடைக்க மாட்டேன்|வீட்டில் இல்லை");
    }

    private static boolean isRescheduleRequest(String s) {
        return has(s, "reschedule|change my delivery|change delivery|change date|different date|later date|another day|next day|postpone|delivery date|date change|tarikh badal|तारीख बदल|தேதியை மாற்ற");
    }

    private static boolean isPartialDate(String s) {
        return has(s, "today|tomorrow|kal|parso|aaj|आज|कल|परसों|நாளை|இன்று|monday|tuesday|wednesday|thursday|friday|saturday|sunday")
                || Pattern.compile("\\d{4}-\\d{2}-\\d{2}").matcher(s).find();
    }

    static String guideMessage(String raw, String reason, Language language) {
        String s = phrase(raw);
        if (isReasonQuestion(s)) {
            String cause = switch (reason == null ? "" : reason) {
                case "ADDRESS_ISSUE" -> language.text(
                        "the delivery address needed confirmation or correction",
                        "डिलीवरी पते की पुष्टि या सुधार की आवश्यकता थी",
                        "delivery address confirm ya update karna zaroori tha",
                        "விநியோக முகவரி உறுதிப்படுத்தப்பட அல்லது திருத்தப்பட வேண்டியிருந்தது");
                case "COD_NOT_READY" -> language.text(
                        "cash on delivery was not ready at the time of attempt",
                        "डिलीवरी के समय नकद भुगतान उपलब्ध नहीं था",
                        "delivery ke waqt cash ready nahi tha",
                        "விநியோகத்தின் போது பணம் தயாராக இல்லை");
                case "CUSTOMER_REFUSED" -> language.text(
                        "the shipment was marked as refused during the attempt",
                        "डिलीवरी के समय पार्सल लेने से मना किया गया था",
                        "attempt ke dauran parcel refuse mark hua tha",
                        "விநியோக முயற்சியின் போது பார்சல் மறுக்கப்பட்டது");
                case "FUTURE_DELIVERY_REQUESTED" -> language.text(
                        "a future delivery date was requested",
                        "भविष्य की डिलीवरी तारीख मांगी गई थी",
                        "future delivery date request ki gayi thi",
                        "எதிர்கால விநியோக தேதி கோரப்பட்டது");
                default -> language.text(
                        "you could not be reached during the previous delivery attempt",
                        "पिछली डिलीवरी कोशिश के समय आपसे संपर्क नहीं हो सका",
                        "pichhli delivery attempt par aapse contact nahi ho saka",
                        "கடந்த விநியோக முயற்சியின் போது உங்களைத் தொடர்பு கொள்ள முடியவில்லை");
            };
            return language.text(
                    "Your last delivery attempt was unsuccessful because " + cause + ". You can choose a delivery day (within the next three days, excluding Sunday) and window (morning, afternoon, or evening).",
                    "पिछली डिलीवरी इसलिए पूरी नहीं हो सकी क्योंकि " + cause + "। आप अगले 3 दिनों में (रविवार छोड़कर) सुबह, दोपहर या शाम चुन सकते हैं।",
                    "Aapki pichhli delivery isliye nahi hui kyunki " + cause + ". Aap agle teen dino mein (Sunday chhodkar) morning, afternoon ya evening choose kar sakte hain.",
                    "உங்கள் கடந்த விநியோகம் தோல்வியடைந்ததற்குக் காரணம்: " + cause + ". அடுத்த மூன்று நாட்களுக்குள் (ஞாயிறு தவிர) காலை, மதியம் அல்லது மாலை நேரத்தைத் தேர்ந்தெடுக்கலாம்.");
        }
        if (isNoCashNote(s)) {
            if ("COD_NOT_READY".equals(reason)) {
                return language.text(
                        "No problem. Since cash isn't ready, you can ask to switch this order to prepaid mode (payment stays pending until completed through the courier link) or reschedule for another day and window (morning, afternoon, or evening).",
                        "कोई बात नहीं। नकद उपलब्ध नहीं होने पर आप प्रीपेड मोड चुन सकते हैं (भुगतान कूरियर लिंक से होगा) या किसी अन्य दिन सुबह/दोपहर/शाम के लिए डिलीवरी रीशेड्यूल कर सकते हैं।",
                        "Koi baat nahi. Agar cash ready nahi hai, to aap prepaid mode choose kar sakte hain (payment courier link se hoga) ya kisi aur din morning/afternoon/evening reschedule kar sakte hain.",
                        "பரவாயில்லை. பணம் தயாராக இல்லாததால், ஆன்லைன் (prepaid) முறைக்கு மாறலாம் அல்லது வேறு நாள் காலை/மதியம்/மாலைக்கு மாற்றலாம்.");
            }
            return language.text(
                    "Payment-mode changes are only available for cash-not-ready deliveries. For this shipment, you can choose a new delivery day and window (morning, afternoon, or evening) or ask for our desk.",
                    "भुगतान मोड बदलाव केवल कैश-नॉट-रेडी डिलीवरी के लिए उपलब्ध है। इस पार्सल के लिए आप नई तारीख और समय चुन सकते हैं या डेस्क से बात कर सकते हैं।",
                    "Payment mode change sirf COD-not-ready shipments ke liye available hai. Is parcel ke liye aap nayi date aur slot choose kar sakte hain ya desk se baat kar sakte hain.",
                    "கட்டண முறை மாற்றம் பணம் தயாராக இல்லாத ஆர்டர்களுக்கு மட்டுமே கிடைக்கும். இந்த பார்சலுக்கு புதிய தேதி மற்றும் நேரத்தைத் தேர்ந்தெடுக்கலாம்.");
        }
        if (isExactTimeRequest(s)) {
            return language.text(
                    "I can't promise an exact clock time like 6 PM, only supported delivery windows: morning, afternoon, or evening. Please share your preferred day (within the next three days, no Sunday) and one of those windows.",
                    "मैं सटीक समय का वादा नहीं कर सकता, केवल सुबह, दोपहर या शाम के स्लॉट उपलब्ध हैं। कृपया पसंदीदा दिन (रविवार छोड़कर) और एक स्लॉट बताएं।",
                    "Exact clock time promise nahi kar sakta, sirf morning, afternoon ya evening windows available hain. Please apna preferred day (Sunday chhodkar) aur window batayein.",
                    "துல்லியமான நேரத்தை உறுதியளிக்க முடியாது; காலை, மதியம் அல்லது மாலை ஆகிய நேரங்கள் மட்டுமே உள்ளன. தயவுசெய்து விருப்பமான நாளும் நேரமும் சொல்லவும்.");
        }
        if (isUnavailableNote(s)) {
            return language.text(
                    "Got it — thanks for letting us know. Please share an alternate day (within the next three days, excluding Sunday) and a preferred window: morning, afternoon, or evening.",
                    "समझ गया — बताने के लिए धन्यवाद। कृपया कोई दूसरा दिन (रविवार छोड़कर) और समय (सुबह, दोपहर या शाम) बताएं।",
                    "Samajh gaya — batane ke liye shukriya. Please koi aur din (Sunday chhodkar) aur slot (morning, afternoon ya evening) batayein.",
                    "புரிந்தது — தெரிவித்ததற்கு நன்றி. தயவுசெய்து வேறு நாள் (ஞாயிறு தவிர) மற்றும் காலை, மதியம் அல்லது மாலை நேரத்தைத் தெரிவிக்கவும்.");
        }
        if (isRescheduleRequest(s) || isPartialDate(s)) {
            return language.text(
                    "Sure, I can help reschedule this delivery. Please share both the exact day (within the next three days, excluding Sunday) and your preferred window: morning, afternoon, or evening.",
                    "ज़रूर, मैं डिलीवरी रीशेड्यूल करने में मदद कर सकता हूँ। कृपया तारीख (आज से +3 दिन, रविवार छोड़कर) और समय (सुबह, दोपहर या शाम) दोनों बताएं।",
                    "Bilkul, delivery reschedule karne mein help kar sakta hoon. Please exact day (agle teen din, Sunday chhodkar) aur window (morning, afternoon ya evening) dono batayein.",
                    "நிச்சயமாக, விநியோகத்தை மாற்ற உதவுகிறேன். தயவுசெய்து தேதி (அடுத்த மூன்று நாட்கள், ஞாயிறு தவிர) மற்றும் காலை, மதியம் அல்லது மாலை இரண்டையும் தெரிவிக்கவும்.");
        }
        return language.opening(reason);
    }

    private static String boundary(String words){return "(?<![\\p{L}\\p{M}\\p{N}])(?:"+words+")(?![\\p{L}\\p{M}\\p{N}])";}
    private static boolean has(String text,String words){return Pattern.compile(boundary(words)).matcher(text).find();}
}
