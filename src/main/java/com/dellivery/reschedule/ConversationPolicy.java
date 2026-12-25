package com.dellivery.reschedule;

import java.util.Set;
import java.util.regex.Pattern;

final class ConversationPolicy {
    enum Kind { STOP, LANGUAGE, PREFERENCE, CONFIRM, AFFIRM, CONFIRM_FIELDS, ADDRESS_DRAFT, HANDOFF, CLOSE_POLITELY, ABUSE_CLOSE, REDIRECT, POLICY_LIMIT, CLARIFY }
    record Input(Kind kind,ActionChoice choice,String command,Language language,NaturalConversation.Draft draft) {
        Input(Kind kind,ActionChoice choice,String command,Language language){this(kind,choice,command,language,null);}
    }
    private static final Pattern SIMPLE_CONFIRM=Pattern.compile("confirm ([1-9][0-9]{0,8}) (address|prepaid|rto)");
    private final SchedulingPolicy schedule;
    ConversationPolicy(SchedulingPolicy schedule) {this.schedule=schedule;}

    Input parse(String raw,ActionChoice current) {
        return parse(raw,current,null,null,null);
    }

    Input parse(String raw,ActionChoice current,String reason,String sourceCity,NaturalConversation.Draft priorDraft) {
        String text=Language.normalize(raw);
        if(Language.withdrawal(raw)) return new Input(Kind.STOP,null,null,null);
        if(text.startsWith("language ")) {
            try {return new Input(Kind.LANGUAGE,null,null,Language.valueOf(text.substring(9).toUpperCase(java.util.Locale.ROOT)));}
            catch(IllegalArgumentException unknown){return clarify();}
        }
        if(Set.of("human","agent","operator","मानव से बात","agent se baat","மனிதருடன் பேச").contains(text)
                ||NaturalConversation.requestsDesk(raw))
            return new Input(Kind.HANDOFF,null,null,null);
        String normalized=Language.scheduleWords(raw);
        if(SIMPLE_CONFIRM.matcher(normalized).matches()) return new Input(Kind.CONFIRM,null,normalized,null);
        var parsed=schedule.parse(normalized,current==null?null:current.schedule());
        if(parsed.kind()==SchedulingPolicy.Kind.CONFIRM) return new Input(Kind.CONFIRM,
                ActionChoice.scheduling(parsed.choice()),parsed.choice().recap(parsed.revision()).toLowerCase(java.util.Locale.ROOT),null);
        if(normalized.startsWith("confirm ") && normalized.matches("confirm [0-9].*"))return clarify();
        if(NaturalConversation.policyLimit(raw))
            return new Input(Kind.POLICY_LIMIT,null,null,null);
        if(NaturalConversation.deniedOrder(raw)) {
            if("CUSTOMER_REFUSED".equals(reason)&&NaturalConversation.firmReturn(raw))
                return preference(ActionChoice.simple(ActionChoice.Kind.RTO));
            return new Input(Kind.CLOSE_POLITELY,null,null,null);
        }
        if(NaturalConversation.abusive(raw))return new Input(Kind.ABUSE_CLOSE,null,null,null);
        if(NaturalConversation.unrelated(raw))return new Input(Kind.REDIRECT,null,null,null);
        if(NaturalConversation.prepaid(raw)) {
            var proposed=ActionChoice.simple(ActionChoice.Kind.PREPAID);
            if(proposed.equals(current)&&NaturalConversation.affirmativePrefix(raw))return new Input(Kind.CONFIRM_FIELDS,proposed,null,null);
            return preference(proposed);
        }
        if(Set.of("return","refuse").contains(text)||NaturalConversation.refusal(raw)) {
            var proposed=ActionChoice.simple(ActionChoice.Kind.RTO);
            if(proposed.equals(current)&&NaturalConversation.affirmativePrefix(raw))return new Input(Kind.CONFIRM_FIELDS,proposed,null,null);
            return preference(proposed);
        }
        if(text.startsWith("address ") && raw!=null && raw.contains("|")) {
            String[] fields=raw.strip().substring(8).split("\\|",-1);
            if(fields.length==4) {
                var draft=new NaturalConversation.Draft(fields[0].strip(),fields[1].strip(),fields[2].strip(),Language.normalize(fields[3]));
                var choice=draft.choice();
                if(choice!=null) return preference(choice);
                if("ADDRESS_ISSUE".equals(reason))return new Input(Kind.ADDRESS_DRAFT,null,null,null,draft);
            }
            return clarify();
        }
        if(parsed.kind()==SchedulingPolicy.Kind.PREFERENCE) return preference(ActionChoice.scheduling(parsed.choice()));
        if(NaturalConversation.affirmative(raw))return new Input(Kind.AFFIRM,null,null,null);
        if("ADDRESS_ISSUE".equals(reason)) {
            var draft=NaturalConversation.address(raw,sourceCity,priorDraft);
            if(draft!=null){var choice=draft.choice();return choice==null?new Input(Kind.ADDRESS_DRAFT,null,null,null,draft):preference(choice);}
        }
        var natural=NaturalConversation.schedule(raw,schedule,current==null?null:current.schedule());
        if(natural!=null&&natural.kind()==SchedulingPolicy.Kind.PREFERENCE){
            var candidate=ActionChoice.scheduling(natural.choice());
            if(current!=null&&current.equals(candidate)&&NaturalConversation.explicitScheduleAgreement(raw))
                return new Input(Kind.CONFIRM_FIELDS,candidate,null,null);
            return preference(candidate);
        }
        return clarify();
    }
    boolean valid(ActionChoice choice,String reason) {
        if(choice==null)return false;
        return switch(choice.kind()) {
            case REATTEMPT -> schedule.allowed(choice.schedule()) && !reason.equals("CUSTOMER_REFUSED");
            case ADDRESS -> reason.equals("ADDRESS_ISSUE");
            case PREPAID -> reason.equals("COD_NOT_READY");
            case RTO -> reason.equals("CUSTOMER_REFUSED");
            default -> false;
        };
    }
    private static Input clarify(){return new Input(Kind.CLARIFY,null,null,null);}
    private static Input preference(ActionChoice choice){return new Input(Kind.PREFERENCE,choice,null,null);}
}
