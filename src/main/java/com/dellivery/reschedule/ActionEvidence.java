package com.dellivery.reschedule;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

final class ActionEvidence {
    record Proof(String state,String reason,Integer count,String digest) {}
    private ActionEvidence() {}

    static boolean eligible(CaseStore.Case row,TmsPort.Snapshot snapshot) {
        return snapshot!=null && row.awb().equals(snapshot.awb()) && row.attempt()==snapshot.attempt()
                && "OPEN".equals(snapshot.status());
    }
    static boolean validHistory(List<TmsPort.Effect> history) {
        if(history==null||history.size()>512) return false;
        var ids=new HashSet<UUID>();
        return history.stream().allMatch(e->e!=null&&e.id()!=null&&ids.add(e.id())&&e.request()!=null
                &&e.attempt()>0&&knownEffect(e));
    }
    private static boolean knownEffect(TmsPort.Effect e) {
        if("REATTEMPT".equals(e.kind())) return e.date()!=null
                &&List.of("morning","afternoon","evening").contains(e.slot()==null?"":e.slot());
        try {
            return ActionChoice.Kind.valueOf(e.kind())!=ActionChoice.Kind.REATTEMPT
                    &&e.bodyDigest()!=null&&e.bodyDigest().matches("[a-f0-9]{64}");
        } catch (IllegalArgumentException|NullPointerException badKind) {return false;}
    }
    static boolean canSend(CaseStore.Case row,TmsPort.Snapshot before,ActionChoice choice) {
        if(!eligible(row,before)||!validHistory(before.history())
                ||before.history().stream().anyMatch(e->e.attempt()==row.attempt()&&e.kind().equals(choice.kind().name()))) return false;
        return switch(choice.kind()) {
            case REATTEMPT -> before.bookedDate()==null&&before.bookedSlot()==null;
            case PREPAID -> "COD".equals(before.paymentMode());
            case ADDRESS -> before.addressDigest()!=null&&before.addressDigest().matches("[a-f0-9]{64}")
                    &&!before.addressDigest().equals(EvidenceDigest.sha256(choice.body()));
            case RTO -> Boolean.FALSE.equals(before.returned());
            case OPT_OUT -> Boolean.FALSE.equals(before.optedOut());
        };
    }
    static String digest(List<TmsPort.Effect> history) {
        return EvidenceDigest.sha256(history.toString());
    }
    static Proof verify(CaseStore.Case target,UUID id,ActionChoice choice,Integer beforeCount,String beforeDigest,
                        TmsPort.Snapshot after) {
        if(after==null||!target.awb().equals(after.awb())||target.attempt()!=after.attempt()
                ||!("OPEN".equals(after.status()) || choice.kind()==ActionChoice.Kind.RTO&&"RETURNED".equals(after.status()))
                ||!validHistory(after.history())||beforeCount==null||after.history().size()<beforeCount
                ||!digest(after.history().subList(0,beforeCount)).equals(beforeDigest)) {
            return new Proof("HELD","HISTORY_UNPROVED",null,null);
        }
        var delta=after.history().subList(beforeCount,after.history().size());
        String digest=digest(after.history());
        if(delta.size()>1) return new Proof("INCIDENT","MULTIPLE_HISTORY_EFFECTS",delta.size(),digest);
        if(delta.size()==1) {
            var effect=delta.getFirst();
            if(effect.request().equals(id)&&effect.attempt()==target.attempt()&&choice.kind().name().equals(effect.kind())
                    &&matches(choice,effect,after)) {
                return new Proof("VERIFIED","ATTRIBUTABLE_EFFECT",1,digest);
            }
        }
        return new Proof("HELD","EFFECT_UNPROVED",delta.size(),digest);
    }
    private static boolean matches(ActionChoice choice,TmsPort.Effect effect,TmsPort.Snapshot after) {
        if(choice.kind()==ActionChoice.Kind.REATTEMPT) {
            var schedule=choice.schedule();
            return schedule.date().equals(effect.date())&&schedule.date().equals(after.bookedDate())
                    &&schedule.slot().name().toLowerCase(Locale.ROOT).equals(effect.slot())
                    &&effect.slot().equals(after.bookedSlot());
        }
        String digest=EvidenceDigest.sha256(choice.body());
        if(!digest.equals(effect.bodyDigest())) return false;
        return switch(choice.kind()) {
            case ADDRESS -> digest.equals(after.addressDigest());
            case PREPAID -> "PREPAID".equals(after.paymentMode());
            case RTO -> Boolean.TRUE.equals(after.returned());
            case OPT_OUT -> Boolean.TRUE.equals(after.optedOut());
            default -> false;
        };
    }
}
