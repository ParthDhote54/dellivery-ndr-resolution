package com.dellivery.reschedule;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.transaction.support.TransactionTemplate;

final class Reschedule {
    static final class Missing extends RuntimeException {}
    static final class Conflict extends RuntimeException {}
    record Reply(String status, int revision, String message) {}
    record View(Reply reply, String contactState, String owner, String optOutSync, String actionState, String reason,
                OffsetDateTime verifiedAt, Integer effectCount, List<CaseStore.Event> timeline, int revision, int ownerEpoch,
                String language, String brand, String quotaState, String actionKind,List<CaseStore.Revision> revisions,
                OffsetDateTime failureAt,OffsetDateTime nextDue) {}
    record Customer(Reply reply, String language, String opening, String confirmation,Long messageSequence) {}
    private record Plan(UUID actionId, Reply reply) {}
    private record Dispatch(UUID permit, String awb, String body, ActionChoice.Kind kind) {}
    private record Read(UUID token, CaseStore.Case target, CaseStore.Action action, ActionChoice choice) {}

    private static final Set<String> SUPPORTED=Set.of("CUSTOMER_NOT_REACHABLE","FUTURE_DELIVERY_REQUESTED","ADDRESS_ISSUE","COD_NOT_READY","CUSTOMER_REFUSED");
    private static final Set<String> RECORDED=Set.of("SENDING","HELD","VERIFIED","INCIDENT");
    private final TransactionTemplate tx;
    private final CaseStore store;
    private final ConversationPolicy policy;
    private final SchedulingPolicy scheduling;
    private final TmsPort tms;
    private final PostgresBudget budget;
    private final int reminderMinutes;
    private final ScopeRouter customerScope = new ScopeRouter();
    private final SessionConversationMemory customerMemory = new SessionConversationMemory();

    void clearCustomerSession(String scope) { customerMemory.clear(scope); }

    Reschedule(TransactionTemplate tx, CaseStore store, SchedulingPolicy policy, TmsPort tms, PostgresBudget budget) {
        this(tx,store,policy,tms,budget,30);
    }

    Reschedule(TransactionTemplate tx,CaseStore store,SchedulingPolicy policy,TmsPort tms,PostgresBudget budget,int reminderMinutes) {
        this.tx=tx;this.store=store;this.scheduling=policy;this.policy=new ConversationPolicy(policy);this.tms=tms;this.budget=budget;
        if(reminderMinutes<1||reminderMinutes>120) throw new IllegalArgumentException("Invalid reminder interval");
        this.reminderMinutes=reminderMinutes;
    }

    Reply turn(UUID id,UUID command,String text) {
        return turn(id,command,text,true);
    }

    Reply turn(UUID id,UUID command,String text,boolean revealAddress) {
        return turn(id,command,text,revealAddress,null);
    }

    Reply turn(UUID id,UUID command,String text,boolean revealAddress,String participantScope) {
        return turn(id,command,text,revealAddress,participantScope,false);
    }

    Reply customerTurn(UUID id,UUID command,String text,String participantScope) {
        if(participantScope==null)throw new Missing();
        return turn(id,command,text,true,participantScope,true);
    }

    private Reply turn(UUID id,UUID command,String text,boolean revealAddress,String participantScope,boolean customer) {
        if(participantScope!=null&&!participantScope.matches("[a-f0-9]{64}"))throw new Missing();
        Plan plan=tx.execute(status->decide(id,command,text,revealAddress,participantScope,customer));
        if(plan.actionId()==null) {
            if(plan.reply()==null) return null;
            // Recheck contact and owner before returning a reply generated under prior authority.
            return tx.execute(status->{
                var row=store.lock(id);
                if(row.suppressed())return null;
                if(!store.sessionActive(row,participantScope))throw new Missing();
                if(row.revision()!=plan.reply().revision())return reply(row,store.latest(id));
                if(row.epoch()>0){
                    var evidence=store.timeline(id);
                    if("CLOSED_POLITELY".equals(plan.reply().status())&&!evidence.isEmpty()
                            &&Set.of("ORDER_DENIAL","ABUSE_HANDOFF").contains(evidence.getFirst().event()))return plan.reply();
                    if("HUMAN_OWNER".equals(plan.reply().status()))return plan.reply();
                    if(customer)return null;
                    return reply(row,store.latest(id));
                }
                return plan.reply();
            });
        }
        return dispatch(id,plan.actionId());
    }

    private Plan decide(UUID id,UUID command,String text,boolean revealAddress,String participantScope,boolean customer) {
        var row=store.lock(id);
        if(!store.sessionActive(row,participantScope))throw new Missing();
        if(Language.withdrawal(text)) {
            store.replyReceived(row);
            store.suppress(row);
            clearCustomerSession(participantScope);
            if(!row.suppressed()) store.event(id,store.repeat(id,command)?null:command,
                    row.contact()==null?"STOP_SCOPE_UNKNOWN":"STOP_LOCAL",row.revision());
            return new Plan(null,null);
        }
        if(row.suppressed()) return new Plan(null,null);
        if(row.epoch()>0){
            if(!store.repeat(id,command)){
                store.replyReceived(row);
                store.event(id,command,"HUMAN_INBOUND",row.revision());
            }
            if(customer)return new Plan(null,null);
            var prior=store.latest(id);
            var existing=reply(row,prior);
            if(existing!=null&&existing.message()!=null)return new Plan(null,existing);
            return new Plan(null,new Reply("HUMAN_OWNER",row.revision(),row.language().text(
                    "Your message has been logged for our support desk. A team member will review this delivery shortly.",
                    "आपका संदेश हमारी सहायता डेस्क को भेज दिया गया है। हमारी टीम जल्द ही समीक्षा करेगी।",
                    "Aapka message hamari support desk ko bhej diya gaya hai. Team jald review karegi.",
                    "உங்கள் செய்தி எங்கள் உதவி அலுவலகத்திற்கு அனுப்பப்பட்டுள்ளது. எங்கள் குழு விரைவில் பரிசீலிக்கும்.")));
        }
        if(store.repeat(id,command)||!canAutomate(row)) return new Plan(null,reply(row,store.latest(id)));
        store.replyReceived(row);
        if(customer) {
            var aside=customerScope.route(text,row.language(),customerMemory.hasUsedJoke(participantScope),
                    ()->customerMemory.tryConsumeJoke(participantScope));
            if(aside.localReply()!=null){
                store.event(id,command,"LOCAL_CONVERSATION",row.revision());
                return new Plan(null,new Reply("CONVERSATION",row.revision(),aside.localReply()));
            }
        }
        var current=store.choice(row);
        NaturalConversation.Draft draft=null;
        String sourceCity=null;
        if(row.reason().equals("ADDRESS_ISSUE")) {
            draft=store.addressDraft(row);sourceCity=store.sourceCity(row);
            if(draft==null&&current!=null&&current.value().kind()==ActionChoice.Kind.ADDRESS){
                var address=current.value().address();draft=new NaturalConversation.Draft(address.line1(),address.landmark(),address.city(),address.pincode());
            }
        }
        var input=policy.parse(text,current==null?null:current.value(),row.reason(),sourceCity,draft);
        var brand=store.policies.lockCurrent(row.brand());
        var detected=customer&&row.language()==Language.UNKNOWN?CustomerConversation.detectScript(text):Language.UNKNOWN;
        if(detected!=Language.UNKNOWN&&brand!=null&&brand.languageAllowed(detected)
                &&input.kind()!=ConversationPolicy.Kind.LANGUAGE){
            store.language(row,detected);
            row=store.find(id);
        }
        var proposedDay=customer?store.proposedDay(row,participantScope):null;
        var latest=store.latest(id);
        boolean alreadyRecorded=latest!=null&&latest.revision()==row.revision()&&RECORDED.contains(latest.state());
        boolean verifiedBooking=latest!=null&&latest.state().equals("VERIFIED")&&latest.kind()==ActionChoice.Kind.REATTEMPT;
        boolean previousNonTerminal=latest!=null&&latest.state().equals("VERIFIED")
                &&Set.of(ActionChoice.Kind.ADDRESS,ActionChoice.Kind.PREPAID).contains(latest.kind());
        boolean canOfferReattempt=brand!=null&&brand.allows(ActionChoice.Kind.REATTEMPT,row.language())
                &&!row.reason().equals("CUSTOMER_REFUSED")&&!verifiedBooking&&(!alreadyRecorded||previousNonTerminal);
        var detectedTopic=customer?CustomerConversation.topic(text):null;
        var topic=input.kind()==ConversationPolicy.Kind.CLARIFY||input.kind()==ConversationPolicy.Kind.REDIRECT
                ||detectedTopic==CustomerConversation.Topic.RESTRICTED_INFORMATION?detectedTopic:null;
        // A conversational answer must never leave a withdrawn proposal eligible for confirmation.
        if(customer&&!alreadyRecorded&&(input.kind()==ConversationPolicy.Kind.CLARIFY
                ||input.kind()==ConversationPolicy.Kind.REDIRECT||input.kind()==ConversationPolicy.Kind.POLICY_LIMIT)
                &&CustomerConversation.withdrawsSchedule(text,topic)){
            if(current!=null&&current.value().kind()==ActionChoice.Kind.REATTEMPT){
                int revision=store.invalidateChoice(row);
                store.event(id,command,"MATERIAL_CHOICE_INVALIDATED",revision);
                String guidance=canOfferReattempt?CustomerConversation.withdrawnSchedule(row.language()):
                        CustomerConversation.scheduleNeedsDesk(row.language(),verifiedBooking);
                return new Plan(null,new Reply("CLARIFY",revision,guidance));
            }
            if(proposedDay!=null){
                store.proposedDay(row,participantScope,null,row.revision());
                proposedDay=null;
            }
        }
        if(topic!=null){
            if(CustomerConversation.rememberable(topic))store.rememberFact(row,participantScope,topic);
            String message=switch(topic){
                case FOLLOW_UP -> CustomerConversation.followUp(store.lastFact(row,participantScope),row.language());
                case RECORDED_INSTRUCTION -> CustomerConversation.recordedInstruction(row.language(),
                        latest!=null&&"VERIFIED".equals(latest.state())?latest.kind():null);
                case STATUS,MISSED,AMBIGUOUS,FRUSTRATION -> canOfferReattempt
                        ?CustomerConversation.answer(topic,text,row.language(),scheduling,proposedDay!=null)
                        :CustomerConversation.scheduleNeedsDesk(row.language(),verifiedBooking);
                default -> CustomerConversation.answer(topic,text,row.language(),scheduling,proposedDay!=null);
            };
            store.event(id,command,"CUSTOMER_CONVERSATION",row.revision());
            return new Plan(null,new Reply("CONVERSATION",row.revision(),message));
        }
        if(input.kind()==ConversationPolicy.Kind.HANDOFF) {
            store.claim(row);store.event(id,command,"REQUESTED_HANDOFF",row.revision());
            return new Plan(null,new Reply("HUMAN_OWNER",row.revision(),row.language().text(
                    "I've transferred this conversation to our support desk. A team member will review your case shortly.",
                    "मैंने यह बातचीत हमारी सहायता डेस्क को सौंप दी है। हमारी टीम जल्द ही आपके मामले की समीक्षा करेगी।",
                    "Maine ye case support desk ko transfer kar diya hai. Team jald review karegi.",
                    "இந்த உரையாடலை எங்கள் உதவி அலுவலகத்திற்கு மாற்றியுள்ளேன். குழு விரைவில் பரிசீலிக்கும்.")));
        }
        if(input.kind()==ConversationPolicy.Kind.CLOSE_POLITELY){
            store.claim(row);store.event(id,command,"ORDER_DENIAL",row.revision());
            return new Plan(null,new Reply("CLOSED_POLITELY",row.revision(),row.language().text(
                    "Thank you. The desk will check the order without changing it.",
                    "धन्यवाद। डेस्क बिना बदलाव किए ऑर्डर की जाँच करेगी।",
                    "Shukriya. Desk order check karegi, bina kisi badlav ke.",
                    "நன்றி. எந்த மாற்றமும் செய்யாமல் அலுவலகம் ஆர்டரைச் சரிபார்க்கும்.")));
        }
        if(input.kind()==ConversationPolicy.Kind.ABUSE_CLOSE){
            store.claim(row);store.event(id,command,"ABUSE_HANDOFF",row.revision());
            return new Plan(null,new Reply("CLOSED_POLITELY",row.revision(),row.language().text(
                    "I'll leave this with the desk. No delivery change has been requested by me.",
                    "यह मामला डेस्क को सौंप रहा हूँ। मैंने डिलीवरी में कोई बदलाव नहीं माँगा है।",
                    "Ye case desk ko de raha hoon. Maine koi delivery change request nahi kiya hai.",
                    "இந்த விவகாரத்தை அலுவலகத்திடம் ஒப்படைக்கிறேன். நான் விநியோக மாற்றத்தைக் கோரவில்லை.")));
        }
        if(input.kind()==ConversationPolicy.Kind.REDIRECT){
            store.event(id,command,"REDIRECT",row.revision());
            return new Plan(null,new Reply("REDIRECT",row.revision(),row.language().text(
                    "I can help with this delivery. Please tell me your delivery preference or ask for the desk.",
                    "मैं इस डिलीवरी में मदद कर सकता हूँ। अपना विकल्प बताएं या डेस्क से संपर्क करें।",
                    "Is delivery ke liye apna option batayein, ya desk se baat karein.",
                    "இந்த விநியோகத்திற்கு உங்கள் விருப்பத்தை தெரிவிக்கவும் அல்லது அலுவலகத்தை அணுகவும்.")));
        }
        if(input.kind()==ConversationPolicy.Kind.POLICY_LIMIT){
            store.event(id,command,"POLICY_LIMIT",row.revision());
            return new Plan(null,new Reply("CLARIFY",row.revision(),row.language().text(
                    "I can help with delivery instructions. Refunds, discounts and free delivery need the authorized desk.",
                    "मैं डिलीवरी निर्देशों में मदद कर सकता हूँ। रिफंड या छूट के लिए अधिकृत डेस्क से संपर्क करें।",
                    "Delivery instructions mein help kar sakta hoon. Refund ya discount ke liye authorized desk se baat karein.",
                    "விநியோக அறிவுறுத்தல்களில் உதவ முடியும். பணத்திருப்பம் அல்லது தள்ளுபடிக்கு அங்கீகரிக்கப்பட்ட அலுவலகத்தை அணுகவும்.")));
        }
        if(input.kind()==ConversationPolicy.Kind.LANGUAGE) {
            if(brand!=null&&brand.languageAllowed(input.language())) {
                store.language(row,input.language());
                store.event(id,command,"LANGUAGE_SELECTED",row.revision());
                var updated=store.find(id);
                if(latest!=null&&RECORDED.contains(latest.state()))return new Plan(null,
                        customer?new Reply(latest.state(),updated.revision(),null):reply(updated,latest));
                return new Plan(null,new Reply(current==null?"OPEN":"RECAP",row.revision(),
                        current==null?(proposedDay!=null?CustomerConversation.requestWindow(proposedDay,updated.language(),scheduling.availableSlots(proposedDay)):opening(updated)):
                                recap(updated,current,revealAddress,participantScope,customer)));
            }
            store.claim(row);store.event(id,command,"BRAND_LANGUAGE_HOLD",row.revision());
            return new Plan(null,new Reply("HUMAN_OWNER",row.revision(),null));
        }
        if(customer&&input.kind()==ConversationPolicy.Kind.CLARIFY&&CustomerConversation.referenceConfirmation(text)&&current!=null
                &&policy.valid(current.value(),row.reason())
                &&(latest==null||latest.revision()<row.revision()||!RECORDED.contains(latest.state()))){
            store.event(id,command,"CONFIRMATION_GUIDANCE",row.revision());
            return new Plan(null,new Reply("RECAP",row.revision(),CustomerConversation.confirmPrompt(row.language())));
        }
        boolean canDraftSchedule=customer&&!row.reason().equals("CUSTOMER_REFUSED")
                &&(current==null||current.value().kind()==ActionChoice.Kind.REATTEMPT)
                &&(latest==null||latest.revision()<row.revision()||!RECORDED.contains(latest.state()));
        if(canDraftSchedule&&input.kind()==ConversationPolicy.Kind.CLARIFY){
            var sameWindowDay=current==null?null:CustomerConversation.sameWindowDay(text,scheduling);
            if(sameWindowDay!=null){
                input=policy.parse(sameWindowDay+" "+current.value().schedule().slot().name().toLowerCase(java.util.Locale.ROOT),
                        current.value(),row.reason(),null,null);
            }
            var requested=CustomerConversation.requestedDay(text,scheduling);
            if(requested!=null){
                int revision=current==null?row.revision():store.invalidateChoice(row);
                var slots=brand!=null&&brand.allows(ActionChoice.Kind.REATTEMPT,row.language())?scheduling.availableSlots(requested):List.<SchedulingPolicy.Slot>of();
                boolean available=!slots.isEmpty();
                store.proposedDay(row,participantScope,available?requested:null,revision);
                store.event(id,command,"SCHEDULE_DAY_GUIDANCE",revision);
                String message=CustomerConversation.requestWindow(requested,row.language(),slots);
                return new Plan(null,new Reply("CLARIFY",revision,message));
            }
            if(current==null&&proposedDay!=null&&scheduling.allowedDate(proposedDay)
                    &&CustomerConversation.windowOnly(text)){
                input=policy.parse(proposedDay+" "+Language.scheduleWords(text).replaceAll("[.!?।]+$",""),null,row.reason(),null,null);
            }else if(proposedDay!=null&&input.kind()==ConversationPolicy.Kind.CLARIFY&&NaturalConversation.schedulingMaterial(text)){
                // A new date or contradictory window can't leave an earlier partial choice armed.
                store.proposedDay(row,participantScope,null,row.revision());
            }
        }
        boolean freshBooking=previousNonTerminal&&input.kind()==ConversationPolicy.Kind.PREFERENCE
                &&input.choice().kind()==ActionChoice.Kind.REATTEMPT;
        if(alreadyRecorded&&!freshBooking) {
            // A verified prior effect cannot be presented as success for a different instruction.
            boolean different=current!=null&&switch(input.kind()){
                case PREFERENCE, CONFIRM_FIELDS -> !current.value().equals(input.choice());
                case CONFIRM -> !current.value().command(row.revision()).equals(input.command());
                case ADDRESS_DRAFT -> true;
                default -> false;
            };
            if(different&&latest.state().equals("VERIFIED")){
                store.claim(row);store.event(id,command,"CONFLICT_AFTER_VERIFIED_EFFECT",row.revision());
                return new Plan(null,new Reply("HUMAN_OWNER",row.revision(),null));
            }
            if(customer&&latest.state().equals("VERIFIED")
                    &&(input.kind()==ConversationPolicy.Kind.CLARIFY||input.kind()==ConversationPolicy.Kind.AFFIRM)){
                store.event(id,command,"CUSTOMER_CONVERSATION",row.revision());
                return new Plan(null,new Reply("CONVERSATION",row.revision(),CustomerConversation.previousActionUnchanged(row.language())));
            }
            store.event(id,command,"ACTION_ALREADY_RECORDED",row.revision());
            return new Plan(null,reply(row,latest));
        }
        if(input.kind()==ConversationPolicy.Kind.ADDRESS_DRAFT&&row.reason().equals("ADDRESS_ISSUE")){
            if(!store.addressAvailable()||brand==null||!brand.allows(ActionChoice.Kind.ADDRESS,row.language())){
                store.event(id,command,"PROTECTED_STORAGE_HOLD",row.revision());
                return new Plan(null,new Reply("PROTECTED_HOLD",row.revision(),null));
            }
            int revision=store.recordAddressDraft(row,input.draft());store.event(id,command,"ADDRESS_CLARIFY",revision);
            return new Plan(null,new Reply("CLARIFY",revision,opening(row)));
        }
        if(input.kind()==ConversationPolicy.Kind.CLARIFY&&row.reason().equals("ADDRESS_ISSUE")
                &&(draft!=null||current!=null&&current.value().kind()==ActionChoice.Kind.ADDRESS)
                &&NaturalConversation.addressMaterial(text)) {
            int revision=store.invalidateChoice(row);
            store.event(id,command,"MATERIAL_CHOICE_INVALIDATED",revision);
            return new Plan(null,new Reply("CLARIFY",revision,opening(row)));
        }
        if(current!=null&&current.value().kind()==ActionChoice.Kind.REATTEMPT
                &&(input.kind()==ConversationPolicy.Kind.CLARIFY&&NaturalConversation.schedulingMaterial(text)
                ||input.kind()==ConversationPolicy.Kind.PREFERENCE&&!policy.valid(input.choice(),row.reason()))) {
            int revision=store.invalidateChoice(row);
            store.event(id,command,"MATERIAL_CHOICE_INVALIDATED",revision);
            return new Plan(null,new Reply("CLARIFY",revision,opening(row)));
        }
        if(input.kind()==ConversationPolicy.Kind.PREFERENCE && policy.valid(input.choice(),row.reason())
                &&brand!=null&&brand.allows(input.choice().kind(),row.language())) {
            if(input.choice().kind()==ActionChoice.Kind.ADDRESS&&!store.addressAvailable()) {
                store.event(id,command,"PROTECTED_STORAGE_HOLD",row.revision());
                return new Plan(null,new Reply("PROTECTED_HOLD",row.revision(),null));
            }
            int revision=store.revise(row,input.choice(),brand.version(),participantScope);
            if(customer&&proposedDay!=null)store.proposedDay(row,participantScope,null,revision);
            store.event(id,command,"RECAP",revision);
            return new Plan(null,new Reply("RECAP",revision,customer?row.language().customerRecap(input.choice(),true):
                    row.language().recap(input.choice(),revision,revealAddress)));
        }
        if(input.kind()==ConversationPolicy.Kind.PREFERENCE&&input.choice().kind()==ActionChoice.Kind.REATTEMPT
                &&!scheduling.allowed(input.choice().schedule())) {
            var date=input.choice().schedule().date();
            if(customer)store.proposedDay(row,participantScope,scheduling.allowedDate(date)?date:null,row.revision());
            store.event(id,command,"WINDOW_UNAVAILABLE",row.revision());
            var slots=brand!=null&&brand.allows(ActionChoice.Kind.REATTEMPT,row.language())?scheduling.availableSlots(date):List.<SchedulingPolicy.Slot>of();
            return new Plan(null,new Reply("CLARIFY",row.revision(),CustomerConversation.requestWindow(date,row.language(),slots)));
        }
        // A bare affirmative may bind only the first, immediately outstanding exact recap.
        // A correction or intervening turn requires explicit current fields or the revision command.
        boolean explicit=current!=null&&((input.kind()==ConversationPolicy.Kind.CONFIRM&&current.value().command(row.revision()).equals(input.command())
                &&(participantScope==null||store.validRecapScope(row,participantScope)))
                ||input.kind()==ConversationPolicy.Kind.CONFIRM_FIELDS&&current.value().equals(input.choice())&&store.validRecapScope(row,participantScope));
        boolean affirmative=false;
        if(current!=null&&input.kind()==ConversationPolicy.Kind.AFFIRM&&row.revision()==1&&latest==null&&store.validRecapScope(row,participantScope)){
            var evidence=store.timeline(id);
            affirmative=!evidence.isEmpty()&&evidence.getFirst().event().equals("RECAP")&&evidence.getFirst().revision()==row.revision();
        }
        if((explicit||affirmative)&&current!=null
                &&policy.valid(current.value(),row.reason())&&brand!=null&&brand.version()==current.policyVersion()
                &&brand.allows(current.value().kind(),row.language())) {
            UUID action=store.conflicting(row,current.value().kind())?null:store.intent(row,current,command,participantScope);
            store.event(id,command,action==null?"ACTION_CONFLICT":"EXACT_CONSENT",row.revision());
            return new Plan(action,new Reply(action==null?"HELD":"PENDING",row.revision(),null));
        }
        // A stale or generic confirmation re-displays the existing recap without authorizing it.
        // Guided questions (reason, cash options, exact clock-time limits, partial dates) answer clearly without premature handoff.
        boolean guided=current==null&&input.kind()==ConversationPolicy.Kind.CLARIFY&&NaturalConversation.isGuidedQuestion(text,row.reason());
        if(current==null&&input.kind()==ConversationPolicy.Kind.CLARIFY&&!text.equalsIgnoreCase("yes")&&!guided) {
            store.clarify(row);
            if(row.clarifications()>=1) {
                store.claim(row);store.event(id,command,"CLARIFICATION_HANDOFF",row.revision());
                return new Plan(null,new Reply("HUMAN_OWNER",row.revision(),row.language().text(
                        "I couldn't safely match that to a delivery instruction, so I've handed this case to our support desk for review.",
                        "मैं इसे सुरक्षित रूप से किसी डिलीवरी निर्देश से नहीं जोड़ सका, इसलिए मैंने यह मामला सहायता डेस्क को सौंप दिया है।",
                        "Main is message ko safely kisi delivery instruction se match nahi kar saka, isliye case support desk ko hand off kar diya hai.",
                        "இதை பாதுகாப்பாக விநியோக அறிவுறுத்தலுடன் பொருத்த முடியவில்லை; எனவே இந்த வழக்கை உதவி அலுவலகத்திடம் ஒப்படைத்துள்ளேன்.")));
            }
        }
        store.event(id,command,"CLARIFY",row.revision());
        String detail;
        if(current!=null)detail=recap(row,current,revealAddress,participantScope,customer);
        else if(row.reason().equals("COD_NOT_READY")&&(brand==null||!brand.allows(ActionChoice.Kind.PREPAID,row.language()))
                &&((input.choice()!=null&&input.choice().kind()==ActionChoice.Kind.PREPAID)
                        ||NaturalConversation.isNoCashNote(NaturalConversation.phrase(text))))
            detail=row.language().prepaidUnavailable(canOfferReattempt);
        else if(customer&&!canOfferReattempt&&(guided||input.kind()==ConversationPolicy.Kind.PREFERENCE
                &&input.choice().kind()==ActionChoice.Kind.REATTEMPT))
            detail=CustomerConversation.scheduleNeedsDesk(row.language(),verifiedBooking);
        else detail=NaturalConversation.guideMessage(text,row.reason(),row.language());
        return new Plan(null,new Reply("CLARIFY",row.revision(),detail));
    }

    private String recap(CaseStore.Case row,CaseStore.StoredChoice choice,boolean revealAddress,String scope,boolean customer) {
        if(choice.value().kind()==ActionChoice.Kind.REATTEMPT&&!scheduling.allowed(choice.value().schedule()))
            return CustomerConversation.requestWindow(choice.value().schedule().date(),row.language(),
                    scheduling.availableSlots(choice.value().schedule().date()));
        if(customer)return row.language().customerRecap(choice.value(),store.validRecapScope(row,scope));
        return row.language().recap(choice.value(),row.revision(),revealAddress);
    }

    private Reply dispatch(UUID id,UUID actionId) {
        var target=store.find(id);
        var stored=store.choice(target);
        if(stored==null) return rejectUnsent(id,actionId,"AUTHORITY_CHANGED");
        var choice=stored.value();
        TmsPort.Snapshot before;
        try {
            if(choice.kind()==ActionChoice.Kind.ADDRESS) {
                String pin=choice.address().pincode();
                var service=budget.read(()->tms.serviceability(pin));
                if(service==null||!pin.equals(service.pincode())||service.serviceable()==null)
                    return rejectUnsent(id,actionId,"PIN_LOOKUP_UNPROVED");
                if(!service.serviceable())
                    return rejectUnsent(id,actionId,"PIN_NOT_SERVICEABLE");
            }
            before=budget.read(()->tms.shipment(target.awb()));
        } catch(TmsPort.Failure|PostgresBudget.Busy unavailable) {
            return rejectUnsent(id,actionId,"PREFLIGHT_UNAVAILABLE");
        }
        if(!ActionEvidence.canSend(target,before,choice)) return rejectUnsent(id,actionId,"PREFLIGHT_HOLD");
        long checkedAt=System.nanoTime();
        Dispatch dispatch;
        try {
            dispatch=budget.await(()->tx.execute(status->reserve(id,actionId,before,checkedAt,choice)));
        } catch(PostgresBudget.Busy deferred) {return rejectUnsent(id,actionId,"BUDGET_DEFERRED");}
        if(dispatch==null) return current(id);
        String result="ACK_RECEIVED";
        try {
            budget.call(dispatch.permit(),()->{tms.mutate(dispatch.awb(),actionId,dispatch.kind(),dispatch.body());return null;});
        } catch(PostgresBudget.Busy deferred){result="LAUNCH_DEFERRED";}
        catch(TmsPort.Failure ambiguous){result="WRITE_"+ambiguous.fault().name();}
        String recorded=result;
        tx.executeWithoutResult(status->{
            var row=store.lock(id);var action=store.lockAction(id,actionId);
            if(action.state().equals("SENDING")) {store.transition(action,"HELD",recorded);store.event(id,null,recorded,row.revision());}
        });
        return "ACK_RECEIVED".equals(recorded)?reconcile(id):current(id);
    }

    private Dispatch reserve(UUID id,UUID actionId,TmsPort.Snapshot before,long checkedAt,ActionChoice checkedChoice) {
        var row=store.lock(id);
        var brand=store.policies.lockCurrent(row.brand());
        var action=store.lockAction(id,actionId);
        var choice=store.choice(row);
        if(!action.state().equals("PENDING")) return null;
        if(!canAutomate(row)||action.revision()!=row.revision()||action.epoch()!=row.epoch()||choice==null||!store.sessionActive(row,action.consentScope())
                ||!choice.value().equals(checkedChoice)||!policy.valid(choice.value(),row.reason())
                ||brand==null||brand.version()!=action.policyVersion()||!brand.allows(action.kind(),row.language())
                ||!ActionEvidence.canSend(row,before,choice.value())
                ||System.nanoTime()-checkedAt>Duration.ofSeconds(5).toNanos()) {
            store.transition(action,"CANCELLED","AUTHORITY_CHANGED");store.event(id,null,"AUTHORITY_CHANGED",row.revision());return null;
        }
        UUID permit=budget.reserve();
        store.sending(action,before.history().size(),ActionEvidence.digest(before.history()),permit);
        store.event(id,null,"SEND_RESERVED",row.revision());
        return new Dispatch(permit,row.awb(),store.wireBody(action),action.kind());
    }

    private Reply rejectUnsent(UUID id,UUID actionId,String reason) {
        return tx.execute(status->{
            var row=store.lock(id);var action=store.lockAction(id,actionId);
            if(action.state().equals("PENDING")) {store.transition(action,"REJECTED",reason);store.event(id,null,reason,row.revision());}
            return reply(row,store.latest(id));
        });
    }

    Reply reconcile(UUID id) {
        Read read=tx.execute(status->{
            var row=store.lock(id);var latest=store.latest(id);
            if(latest==null) return null;
            var action=store.lockAction(id,latest.id());var stored=store.choice(row);
            UUID token=UUID.randomUUID();
            return stored!=null&&action.revision()==row.revision()&&store.claimRead(action,token)
                    ?new Read(token,row,action,stored.value()):null;
        });
        if(read==null) return current(id);
        ActionEvidence.Proof observed;
        try {
            var after=budget.read(()->tms.shipment(read.target().awb()));
            observed=ActionEvidence.verify(read.target(),read.action().id(),read.choice(),read.action().beforeCount(),
                    read.action().beforeDigest(),after);
        } catch(PostgresBudget.Busy|TmsPort.Failure unavailable) {
            observed=new ActionEvidence.Proof("HELD","READBACK_UNAVAILABLE",null,null);
        }
        var proof=observed;
        return tx.execute(status->{
            var row=store.lock(id);var action=store.lockAction(id,read.action().id());
            if(store.finishRead(action,read.token(),proof.state(),proof.reason(),proof.count(),proof.digest()))
                store.event(id,null,proof.reason(),action.revision());
            return reply(row,store.latest(id));
        });
    }

    void claim(UUID id) {claim(id,0);}
    void claim(UUID id,int expectedEpoch) {
        tx.executeWithoutResult(status->{
            var row=store.lock(id);
            if(row.epoch()!=expectedEpoch||row.epoch()!=0)throw new Conflict();
            store.claim(row);store.event(id,null,"HUMAN_OWNER",row.revision());
        });
    }

    void humanQuestion(UUID id,UUID command,int expectedEpoch,int expectedRevision) {
        tx.executeWithoutResult(status->{
            var row=store.lock(id);
            var action=store.latest(id);
            if(row.suppressed()||row.contact()==null||row.epoch()==0||row.epoch()!=expectedEpoch||row.revision()!=expectedRevision
                    ||action!=null&&Set.of("PENDING","SENDING","HELD","INCIDENT","VERIFIED").contains(action.state()))
                throw new Conflict();
            var policy=store.policies.lockCurrent(row.brand());
            if(policy==null||!policy.languageAllowed(row.language()))throw new Conflict();
            if(store.repeat(id,command))return;
            var events=store.timeline(id);
            if(!events.isEmpty()&&events.getFirst().event().equals("HUMAN_QUESTION_ACCEPTED_SYNTHETIC"))throw new Conflict();
            store.event(id,command,"HUMAN_QUESTION_ACCEPTED_SYNTHETIC",row.revision());
        });
    }

    String open(UUID id) {
        var target=store.find(id);
        if(!canAutomate(target)) return null;
        if(target.openedAt()!=null) return target.repliedAt()==null&&store.latest(id)==null?opening(target):null;
        if(store.latest(id)!=null) return null;
        var before=budget.read(()->tms.shipment(target.awb()));
        if(!ActionEvidence.eligible(target,before)||!ActionEvidence.validHistory(before.history())) return null;
        return tx.execute(status->{
            var row=store.lock(id);
            if(!canAutomate(row)||!ActionEvidence.eligible(row,before)||store.latest(id)!=null)return null;
            var brand=store.policies.lockCurrent(row.brand());
            if(brand==null)return null;
            if(row.language()!=Language.UNKNOWN&&!brand.languageAllowed(row.language()))store.language(row,Language.UNKNOWN);
            if(store.opened(row,reminderMinutes)) store.event(id,null,"OPENING_ACCEPTED_SYNTHETIC",row.revision());
            return opening(store.find(id));
        });
    }

    Customer customer(UUID id) {
        return customer(id,null);
    }

    Customer customer(UUID id,String participantScope) {
        return tx.execute(status->{
            var row=store.lock(id);var latest=store.latest(id);
            if(!store.sessionActive(row,participantScope))throw new Missing();
            var current=store.choice(row);
            boolean ownsRecap=participantScope==null||store.validRecapScope(row,participantScope);
            String confirmation=canAutomate(row)&&current!=null&&ownsRecap&&policy.valid(current.value(),row.reason())
                    &&(latest==null||latest.revision()<row.revision()||!RECORDED.contains(latest.state()))
                    ?current.value().command(row.revision()):null;
            var events=store.timeline(id);
            var last=events.isEmpty()?null:events.getFirst();
            boolean humanMessage=!row.suppressed()&&row.epoch()>0&&last!=null&&last.event().equals("HUMAN_QUESTION_ACCEPTED_SYNTHETIC");
            String opening=humanMessage?opening(row):confirmation!=null?row.language().customerRecap(current.value(),true):
                    canAutomate(row)&&row.openedAt()!=null&&row.repliedAt()==null?opening(row):null;
            if(opening==null&&participantScope!=null&&canAutomate(row)&&current==null){
                var day=store.proposedDay(row,participantScope);
                if(day!=null)opening=CustomerConversation.requestWindow(day,row.language(),scheduling.availableSlots(day));
            }
            return new Customer(reply(row,latest),row.language().name(),opening,confirmation,humanMessage?last.sequence():null);
        });
    }

    String evaluatorFixture(UUID id) {
        return store.find(id).awb();
    }

    View view(UUID id) {
        return tx.execute(status->{
            var row=store.lock(id); var action=store.latest(id);
            String contact=row.suppressed()?"SUPPRESSED":row.contact()==null?"SCOPE_UNKNOWN":"IN_SCOPE";
            return new View(reply(row,action),contact,row.epoch()>0?"HUMAN":"AUTOMATION",store.syncState(row),
                    action==null?null:action.state(),action==null?null:action.reason(),action==null?null:action.verifiedAt(),
                    action==null?null:action.effectCount(),store.timeline(id),row.revision(),row.epoch(),row.language().name(),
                    row.brand(),budget.state(),action==null?null:action.kind().name(),store.revisions(id),row.observedAt(),row.dueAt());
        });
    }

    private Reply current(UUID id) {return tx.execute(status->reply(store.lock(id),store.latest(id)));}
    private Reply reply(CaseStore.Case row,CaseStore.Action action) {
        if(row.suppressed())return null;
        if(!canAutomate(row))return new Reply(row.epoch()>0?"HUMAN_OWNER":"PROTECTED_HOLD",row.revision(),null);
        if(row.revision()>0&&(action==null||action.revision()<row.revision())){
            var current=store.choice(row);
            if(current!=null&&policy.valid(current.value(),row.reason()))
                return new Reply("RECAP",row.revision(),row.language().recap(current.value(),row.revision(),false));
        }
        if(action==null)return new Reply("OPEN",row.revision(),opening(row));
        String message=action.state().equals("VERIFIED")?row.language().verified(action.kind()):null;
        return new Reply(action.state(),row.revision(),message);
    }
    static boolean canAutomate(CaseStore.Case row) {
        return !row.suppressed()&&row.contact()!=null&&row.epoch()==0&&row.covered()&&SUPPORTED.contains(row.reason());
    }
    private String opening(CaseStore.Case row){
        var brand=store.policies.current(row.brand());
        boolean unavailablePrepaid=row.language()!=Language.UNKNOWN&&row.reason().equals("COD_NOT_READY")
                &&(brand==null||!brand.allows(ActionChoice.Kind.PREPAID,row.language()));
        String message=unavailablePrepaid
                ?row.language().prepaidUnavailable(brand!=null&&brand.allows(ActionChoice.Kind.REATTEMPT,row.language()))
                :row.language().opening(row.reason());
        if(brand==null||!brand.tone().equals("FORMAL")||row.language()==Language.UNKNOWN)return message;
        return row.language().text("Please review the delivery options. ","कृपया डिलीवरी के विकल्प देखें। ",
                "Kripya delivery options dekhein. ","தயவுசெய்து விநியோக விருப்பங்களைப் பாருங்கள். ")+message;
    }
}
