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
    private static final String NEGATION="no|not|don't|dont|do not|never|cannot|can't|nahi|nahin|nhi|नहीं|नही|मत|இல்லை|வேண்டாம்|முடியாது";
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
        return has(phrase(raw),"refund|discount|free delivery|रिफंड|छूट|मुफ्त डिलीवरी|பணத்தைத் திருப்பித் தரவும்|தள்ளுபடி|இலவச விநியோகம்");
    }

    static boolean deniedOrder(String raw) {
        String s=phrase(raw);
        return has(s,"wrong number|not my order|did not order|didn't order|not ordered|never ordered|not ordered by me|not recognize|dont recognize|don't recognize|not sure who ordered|mera order nahi|maine (?:ye |yeh |is |ye wala )?order nahi|order nahi kiya|मैंने (?:यह |ये |इस |कोई |यहाँ )?ऑर्डर नहीं किया|मेरा ऑर्डर नहीं|गलत नंबर|நான் (?:இந்த |எந்த )?ஆர்டர் செய்யவில்லை|என் ஆர்டர் இல்லை|தவறான எண்");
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
        return has(s,"don't want|do not want|dont want|nahi chahiye|nahin chahiye|नहीं चाहिए|வேண்டாம்")
                &&!has(s,"pay|payment|online|cash|prepaid|भुगतान|पैसे|பணம்|செலுத்த|contact|message|call|delivery slot|morning|afternoon|evening|subah|shaam|सुबह|शाम|காலை|மாலை");
    }

    static SchedulingPolicy.Input schedule(String raw,SchedulingPolicy policy,SchedulingPolicy.Choice current) {
        String s=withoutLeadingContext(raw,"i was not at home|i wasn't at home|i was not home|main ghar pe nahi tha|main ghar par nahi tha|main ghar pe nahi thi|mai ghar pe nahi tha|मैं घर पर नहीं था|நான் வீட்டில் இல்லை");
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

    private static String boundary(String words){return "(?<![\\p{L}\\p{M}\\p{N}])(?:"+words+")(?![\\p{L}\\p{M}\\p{N}])";}
    private static boolean has(String text,String words){return Pattern.compile(boundary(words)).matcher(text).find();}
}
