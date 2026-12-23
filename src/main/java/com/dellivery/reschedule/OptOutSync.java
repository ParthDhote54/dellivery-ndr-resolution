package com.dellivery.reschedule;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

final class OptOutSync {
    private record Obligation(UUID id,String state,Integer count,String digest) {}
    private record Reservation(UUID permit,UUID id,String awb) {}
    private record Read(UUID token,CaseStore.Case row,Obligation obligation) {}
    private static final ActionChoice CHOICE=ActionChoice.simple(ActionChoice.Kind.OPT_OUT);
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final UUID tenant;
    private final CaseStore cases;
    private final PostgresBudget budget;
    private final TmsPort tms;

    OptOutSync(JdbcTemplate jdbc,TransactionTemplate tx,UUID tenant,CaseStore cases,PostgresBudget budget,TmsPort tms) {
        this.jdbc=jdbc;this.tx=tx;this.tenant=tenant;this.cases=cases;this.budget=budget;this.tms=tms;
    }
    String sync(UUID id) {
        var target=cases.find(id);
        if(!target.suppressed()) throw new Reschedule.Conflict();
        var obligation=find(target,false);
        if(obligation==null) throw new Reschedule.Conflict();
        if(!obligation.state().equals("PENDING")) return reconcile(id);
        TmsPort.Snapshot before;
        try {before=budget.read(()->tms.shipment(target.awb()));}
        catch(TmsPort.Failure|PostgresBudget.Busy unavailable){return "PENDING";}
        if(!ActionEvidence.canSend(target,before,CHOICE)) {
            tx.executeWithoutResult(status->{
                var row=cases.lock(id);var locked=find(row,true);
                if(locked.state().equals("PENDING")){
                    jdbc.update("UPDATE opt_out_obligation SET state='HELD',reason='PREFLIGHT_UNPROVED' WHERE tenant_id=? AND shipment_id=?",
                            tenant,row.shipment());
                    cases.event(id,null,"OPT_OUT_PREFLIGHT_HELD",row.revision());
                }
            });
            return "HELD";
        }
        Reservation send;
        try {
            long checked=System.nanoTime();
            send=budget.await(()->tx.execute(status->{
                var row=cases.lock(id);var locked=find(row,true);
                if(!row.suppressed()||!locked.state().equals("PENDING")||!ActionEvidence.canSend(row,before,CHOICE)
                        ||System.nanoTime()-checked>java.time.Duration.ofSeconds(5).toNanos()) return null;
                UUID permit=budget.reserve();
                jdbc.update("""
                        UPDATE opt_out_obligation SET state='SENDING',reason='POSSIBLE_SEND',before_count=?,before_sha256=?,
                            updated_at=clock_timestamp(),launch_token=? WHERE tenant_id=? AND shipment_id=?
                        """,before.history().size(),ActionEvidence.digest(before.history()),permit,tenant,row.shipment());
                cases.event(id,null,"OPT_OUT_RESERVED",row.revision());
                return new Reservation(permit,locked.id(),row.awb());
            }));
        }catch(PostgresBudget.Busy busy){return cases.syncState(target);}
        if(send==null)return cases.syncState(target);
        String outcome="ACK_RECEIVED";
        try {budget.call(send.permit(),()->{tms.mutate(send.awb(),send.id(),CHOICE.kind(),CHOICE.body());return null;});}
        catch(PostgresBudget.Busy deferred){outcome="LAUNCH_DEFERRED";}
        catch(TmsPort.Failure failure){outcome="WRITE_"+failure.fault().name();}
        String recorded=outcome;
        tx.executeWithoutResult(status->{
            var row=cases.lock(id);var locked=find(row,true);
            if(locked.state().equals("SENDING")){
                jdbc.update("UPDATE opt_out_obligation SET state='HELD',reason=?,updated_at=clock_timestamp() WHERE tenant_id=? AND shipment_id=?",
                        recorded,tenant,row.shipment());
                cases.event(id,null,"OPT_OUT_"+recorded,row.revision());
            }
        });
        return "ACK_RECEIVED".equals(recorded)?reconcile(id):"HELD";
    }
    private String reconcile(UUID id) {
        Read read=tx.execute(status->{
            var row=cases.lock(id);var locked=find(row,true);
            if(locked==null)return null;
            UUID token=UUID.randomUUID();
            int claimed=jdbc.update("""
                    UPDATE opt_out_obligation SET read_token=?,read_until=clock_timestamp()+interval '30 seconds'
                    WHERE tenant_id=? AND shipment_id=? AND before_count IS NOT NULL
                      AND (state='HELD' OR (state='SENDING' AND updated_at<clock_timestamp()-interval '15 seconds'))
                      AND (read_until IS NULL OR read_until<clock_timestamp())
                    """,token,tenant,row.shipment());
            return claimed==1?new Read(token,row,locked):null;
        });
        if(read==null)return cases.syncState(cases.find(id));
        ActionEvidence.Proof observed;
        try {
            var snapshot=budget.read(()->tms.shipment(read.row().awb()));
            observed=ActionEvidence.verify(read.row(),read.obligation().id(),CHOICE,read.obligation().count(),read.obligation().digest(),snapshot);
        }catch(TmsPort.Failure|PostgresBudget.Busy failure){observed=new ActionEvidence.Proof("HELD","READBACK_UNAVAILABLE",null,null);}
        var proof=observed;
        return tx.execute(status->{
            var row=cases.lock(id);
            if(jdbc.update("""
                    UPDATE opt_out_obligation SET state=?,reason=?,after_sha256=?,read_token=NULL,read_until=NULL,
                      updated_at=clock_timestamp() WHERE tenant_id=? AND shipment_id=? AND read_token=? AND read_until>=clock_timestamp()
                    """,proof.state(),proof.reason(),proof.digest(),tenant,row.shipment(),read.token())==1)
                cases.event(id,null,"OPT_OUT_"+proof.state(),row.revision());
            return cases.syncState(row);
        });
    }
    private Obligation find(CaseStore.Case row,boolean lock) {
        return jdbc.query("""
                SELECT id,state,before_count,before_sha256 FROM opt_out_obligation WHERE tenant_id=? AND shipment_id=?
                """+(lock?" FOR UPDATE":""),(r,n)->new Obligation(r.getObject(1,UUID.class),r.getString(2),
                r.getObject(3,Integer.class),r.getString(4)),tenant,row.shipment()).stream().findFirst().orElse(null);
    }
}
