package com.dellivery.reschedule;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** The local channel records accepted synthetic messages atomically in PostgreSQL. */
final class ReminderWork {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final UUID tenant;
    private final CaseStore cases;
    private final Reschedule workflow;
    private final OptOutSync optOut;
    private final int reminderMinutes;
    private final int handoffMinutes;

    ReminderWork(JdbcTemplate jdbc,TransactionTemplate tx,UUID tenant,CaseStore cases,Reschedule workflow,OptOutSync optOut,
                 int reminderMinutes,int handoffMinutes) {
        if(reminderMinutes<1||handoffMinutes<=reminderMinutes||handoffMinutes>240) throw new IllegalArgumentException("Invalid silence timing");
        this.jdbc=jdbc;this.tx=tx;this.tenant=tenant;this.cases=cases;this.workflow=workflow;this.optOut=optOut;
        this.reminderMinutes=reminderMinutes;this.handoffMinutes=handoffMinutes;
    }

    void tick() {
        var due=jdbc.query("""
                SELECT id FROM ndr_case WHERE tenant_id=? AND due_at<=clock_timestamp()
                ORDER BY due_at,id LIMIT 10
                """,(r,n)->r.getObject(1,UUID.class),tenant);
        for(UUID id:due) processDue(id);
        var debt=jdbc.query("""
                SELECT DISTINCT ON(o.shipment_id) c.id FROM opt_out_obligation o
                JOIN ndr_case c ON (c.tenant_id,c.shipment_id)=(o.tenant_id,o.shipment_id)
                WHERE o.tenant_id=? AND o.state='PENDING' ORDER BY o.shipment_id,c.failed_attempt DESC LIMIT 1
                """,(r,n)->r.getObject(1,UUID.class),tenant);
        if(!debt.isEmpty()) {optOut.sync(debt.getFirst());return;}
        var opening=jdbc.query("""
                SELECT c.id FROM ndr_case c JOIN shipment s ON (s.tenant_id,s.id)=(c.tenant_id,c.shipment_id)
                JOIN contact_guard g ON (g.tenant_id,g.id)=(s.tenant_id,s.contact_id)
                WHERE c.tenant_id=? AND c.opened_at IS NULL AND c.replied_at IS NULL AND c.owner_epoch=0
                  AND NOT g.suppressed AND c.observed_at>clock_timestamp()-interval '24 hours'
                  AND (c.target_verified OR EXISTS(SELECT 1 FROM scan_member m JOIN intake_scan i
                    ON (i.tenant_id,i.id)=(m.tenant_id,m.scan_id)
                    WHERE m.tenant_id=c.tenant_id AND m.case_id=c.id AND i.state='COMPLETE'))
                  AND NOT EXISTS(SELECT 1 FROM shipment_action a WHERE a.tenant_id=c.tenant_id AND a.case_id=c.id)
                ORDER BY c.observed_at,c.id LIMIT 1
                """,(r,n)->r.getObject(1,UUID.class),tenant);
        if(!opening.isEmpty()) workflow.open(opening.getFirst());
    }

    void processDue(UUID id) {
        tx.executeWithoutResult(status->{
            var row=cases.lock(id);
            Boolean due=jdbc.queryForObject("SELECT due_at<=clock_timestamp() FROM ndr_case WHERE tenant_id=? AND id=?",
                    Boolean.class,tenant,id);
            if(!Boolean.TRUE.equals(due))return;
            if(!Reschedule.canAutomate(row)||row.repliedAt()!=null||cases.latest(id)!=null||row.openedAt()==null){
                jdbc.update("UPDATE ndr_case SET due_at=NULL WHERE tenant_id=? AND id=?",tenant,id);return;
            }
            boolean elapsed=Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT opened_at+?*interval '1 minute'<=clock_timestamp() FROM ndr_case WHERE tenant_id=? AND id=?
                    """,Boolean.class,handoffMinutes,tenant,id));
            if(elapsed||row.reminderAt()!=null){
                cases.claim(row);cases.event(id,null,"SILENCE_HANDOFF",row.revision());return;
            }
            jdbc.update("""
                    UPDATE ndr_case SET reminder_at=clock_timestamp(),due_at=opened_at+?*interval '1 minute'
                    WHERE tenant_id=? AND id=? AND reminder_at IS NULL
                    """,handoffMinutes,tenant,id);
            cases.event(id,null,"REMINDER_ACCEPTED_SYNTHETIC",row.revision());
        });
    }
}
