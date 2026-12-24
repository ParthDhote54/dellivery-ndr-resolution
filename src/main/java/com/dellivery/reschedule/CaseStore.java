package com.dellivery.reschedule;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

final class CaseStore {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    record Case(UUID id, UUID shipment, String awb, UUID contact, int attempt, String reason,
                int revision, int epoch, boolean suppressed, boolean covered, String brand, Language language,
                OffsetDateTime openedAt, OffsetDateTime repliedAt, OffsetDateTime reminderAt, int clarifications,
                OffsetDateTime observedAt,OffsetDateTime dueAt) {}
    record StoredChoice(ActionChoice value, int policyVersion) {}
    record Action(UUID id, int revision, int epoch, String state, String reason, String body,
                  Integer beforeCount, String beforeDigest, OffsetDateTime verifiedAt, Integer effectCount,
                ActionChoice.Kind kind, int policyVersion,String consentScope) {}
    record Event(long sequence, String event, int revision, OffsetDateTime at) {}
    record CaseReference(UUID id, String reason) {}
    record Revision(int revision,String kind,LocalDate date,String slot,int policyVersion,String state,
                    OffsetDateTime consentAt,OffsetDateTime verifiedAt) {}

    private final JdbcTemplate jdbc;
    private final UUID tenant;
    private final ProtectedData protectedData;
    final BrandPolicies policies;

    CaseStore(JdbcTemplate jdbc, UUID tenant) {
        this(jdbc, tenant, new ProtectedData(""));
    }

    CaseStore(JdbcTemplate jdbc, UUID tenant, ProtectedData protectedData) {
        this.jdbc = jdbc;
        this.tenant = tenant;
        this.protectedData = protectedData;
        this.policies = new BrandPolicies(jdbc, tenant);
    }

    Case lock(UUID id) {
        Case snapshot = find(id);
        if (snapshot.contact() != null) {
            jdbc.queryForObject("SELECT id FROM contact_guard WHERE tenant_id=? AND id=? FOR UPDATE",
                    UUID.class, tenant, snapshot.contact());
        }
        jdbc.queryForObject("SELECT id FROM shipment WHERE tenant_id=? AND id=? FOR UPDATE",
                UUID.class, tenant, snapshot.shipment());
        jdbc.queryForObject("SELECT id FROM ndr_case WHERE tenant_id=? AND id=? FOR UPDATE", UUID.class, tenant, id);
        return find(id);
    }

    Case find(UUID id) {
        return jdbc.query("""
                SELECT c.id,c.shipment_id,s.synthetic_awb,s.contact_id,c.failed_attempt,c.reason,c.revision,c.owner_epoch,
                       coalesce(g.suppressed,false),
                       c.target_verified OR EXISTS(SELECT 1 FROM scan_member m JOIN intake_scan i ON (i.tenant_id,i.id)=(m.tenant_id,m.scan_id)
                              WHERE m.tenant_id=c.tenant_id AND m.case_id=c.id AND i.state='COMPLETE'),
                       c.brand,c.language,c.opened_at,c.replied_at,c.reminder_at,c.clarifications,c.observed_at,c.due_at
                FROM ndr_case c JOIN shipment s ON (s.tenant_id,s.id)=(c.tenant_id,c.shipment_id)
                LEFT JOIN contact_guard g ON (g.tenant_id,g.id)=(s.tenant_id,s.contact_id)
                WHERE c.tenant_id=? AND c.id=?
                """, (r, n) -> new Case(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getString(3),
                r.getObject(4, UUID.class), r.getInt(5), r.getString(6), r.getInt(7), r.getInt(8),
                r.getBoolean(9), r.getBoolean(10),r.getString(11),Language.valueOf(r.getString(12)),
                r.getObject(13,OffsetDateTime.class),r.getObject(14,OffsetDateTime.class),
                r.getObject(15,OffsetDateTime.class),r.getInt(16),r.getObject(17,OffsetDateTime.class),
                r.getObject(18,OffsetDateTime.class)), tenant, id).stream().findFirst().orElseThrow(Reschedule.Missing::new);
    }

    UUID findByAwb(String awb) {
        return jdbc.query("""
                SELECT c.id FROM ndr_case c JOIN shipment s ON (s.tenant_id,s.id)=(c.tenant_id,c.shipment_id)
                WHERE c.tenant_id=? AND s.synthetic_awb=? ORDER BY failed_attempt DESC LIMIT 1
                """, (r,n)->r.getObject(1,UUID.class),tenant,awb).stream().findFirst().orElseThrow(Reschedule.Missing::new);
    }

    List<CaseReference> cases(UUID after) {
        return jdbc.query("""
                SELECT id,reason FROM ndr_case WHERE tenant_id=? AND id>?
                ORDER BY id LIMIT 50
                """, (r, n) -> new CaseReference(r.getObject(1, UUID.class), r.getString(2)), tenant, after);
    }

    boolean repeat(UUID id, UUID command) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM case_timeline WHERE tenant_id=? AND case_id=? AND command_id=?)
                """, Boolean.class, tenant, id, command));
    }

    StoredChoice choice(Case row) {
        return jdbc.query("""
                SELECT delivery_date,slot,kind,protected_body,policy_version
                FROM schedule_choice WHERE tenant_id=? AND case_id=? AND revision=?
                """, (r,n)-> {
                    var kind=ActionChoice.Kind.valueOf(r.getString(3));
                    var value=switch(kind) {
                        case REATTEMPT -> ActionChoice.scheduling(new SchedulingPolicy.Choice(
                                r.getObject(1,LocalDate.class),SchedulingPolicy.Slot.valueOf(r.getString(2))));
                        case ADDRESS -> new ActionChoice(kind,null,protectedData.decrypt(r.getString(4),choiceBinding(row.id(),row.revision())));
                        default -> ActionChoice.simple(kind);
                    };
                    return new StoredChoice(value,r.getInt(5));
                },tenant,row.id(),row.revision()).stream().findFirst().orElse(null);
    }

    boolean addressAvailable() { return protectedData.available(); }

    int revise(Case row, ActionChoice choice,int policyVersion,String recapScope) {
        int next=row.revision()+1;
        var schedule=choice.schedule();
        String protectedBody=choice.kind()==ActionChoice.Kind.ADDRESS
                ? protectedData.encrypt(choice.body(),choiceBinding(row.id(),next)) : null;
        jdbc.update("""
                INSERT INTO schedule_choice(tenant_id,case_id,revision,delivery_date,slot,kind,protected_body,policy_version)
                VALUES (?,?,?,?,?,?,?,?)
                """,tenant,row.id(),next,schedule==null?null:schedule.date(),schedule==null?null:schedule.slot().name(),
                choice.kind().name(),protectedBody,policyVersion);
        jdbc.update("UPDATE ndr_case SET revision=?,clarifications=0,address_draft_ciphertext=NULL,recap_scope=? WHERE tenant_id=? AND id=?",next,recapScope,tenant,row.id());
        cancelPending(row.id(),"NEW_REVISION");
        return next;
    }

    private String choiceBinding(UUID caseId,int revision) { return tenant+":"+caseId+":"+revision+":choice"; }
    private String actionBinding(UUID actionId) { return tenant+":"+actionId+":action"; }

    String sourceCity(Case row) {
        if(!protectedData.available())return null;
        String encrypted=jdbc.queryForObject("SELECT source_city_ciphertext FROM ndr_case WHERE tenant_id=? AND id=?",
                String.class,tenant,row.id());
        return encrypted==null?null:protectedData.decrypt(encrypted,tenant+":"+row.id()+":source-city");
    }

    NaturalConversation.Draft addressDraft(Case row) {
        if(!protectedData.available())return null;
        String encrypted=jdbc.queryForObject("SELECT address_draft_ciphertext FROM ndr_case WHERE tenant_id=? AND id=?",
                String.class,tenant,row.id());
        return encrypted==null?null:JSON.readValue(protectedData.decrypt(encrypted,draftBinding(row.id())),NaturalConversation.Draft.class);
    }

    int recordAddressDraft(Case row,NaturalConversation.Draft draft) {
        if(!protectedData.available())throw new Reschedule.Conflict();
        int revision=choice(row)==null?row.revision():row.revision()+1;
        String encrypted=protectedData.encrypt(JSON.writeValueAsString(draft),draftBinding(row.id()));
        int changed=jdbc.update("""
                UPDATE ndr_case SET address_draft_ciphertext=?,revision=?,clarifications=0,recap_scope=NULL
                WHERE tenant_id=? AND id=? AND revision=?
                """,encrypted,revision,tenant,row.id(),row.revision());
        if(changed!=1)throw new Reschedule.Conflict();
        if(revision!=row.revision())cancelPending(row.id(),"NEW_REVISION");
        return revision;
    }

    private String draftBinding(UUID caseId){return tenant+":"+caseId+":address-draft";}

    int invalidateChoice(Case row) {
        int revision=row.revision()+1;
        int changed=jdbc.update("""
                UPDATE ndr_case SET revision=?,recap_scope=NULL,clarifications=0,address_draft_ciphertext=NULL
                WHERE tenant_id=? AND id=? AND revision=?
                """,revision,tenant,row.id(),row.revision());
        if(changed!=1)throw new Reschedule.Conflict();
        cancelPending(row.id(),"NEW_REVISION");
        return revision;
    }

    boolean validRecapScope(Case row,String scope){
        if(scope==null||!scope.matches("[a-f0-9]{64}"))return false;
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM ndr_case c JOIN participant_session p ON p.token_hash=c.recap_scope
                  AND p.tenant_id=c.tenant_id AND p.case_id=c.id
                  WHERE c.tenant_id=? AND c.id=? AND c.revision=? AND c.recap_scope=?
                  AND p.expires_at>clock_timestamp() AND NOT p.revoked AND p.purpose IN ('CUSTOMER','EVALUATOR'))
                """,Boolean.class,tenant,row.id(),row.revision(),scope));
    }

    boolean sessionActive(Case row,String scope){
        if(scope==null)return true;
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM participant_session WHERE token_hash=? AND tenant_id=? AND case_id=?
                  AND expires_at>clock_timestamp() AND NOT revoked AND purpose IN ('CUSTOMER','EVALUATOR'))
                """,Boolean.class,scope,tenant,row.id()));
    }

    LocalDate proposedDay(Case row,String scope) {
        return jdbc.query("""
                SELECT proposed_day FROM participant_session
                WHERE tenant_id=? AND case_id=? AND token_hash=? AND purpose='CUSTOMER'
                  AND NOT revoked AND expires_at>clock_timestamp() AND proposed_day_revision=? AND proposed_day IS NOT NULL
                """,(r,n)->r.getObject(1,LocalDate.class),tenant,row.id(),scope,row.revision())
                .stream().findFirst().orElse(null);
    }

    void proposedDay(Case row,String scope,LocalDate date,int revision) {
        if(jdbc.update("""
                UPDATE participant_session SET proposed_day=?,proposed_day_revision=?
                WHERE tenant_id=? AND case_id=? AND token_hash=? AND purpose='CUSTOMER'
                  AND NOT revoked AND expires_at>clock_timestamp()
                """,date,date==null?null:revision,tenant,row.id(),scope)!=1)throw new Reschedule.Missing();
    }

    CustomerConversation.Topic lastFact(Case row,String scope) {
        return jdbc.query("""
                SELECT last_fact FROM participant_session WHERE tenant_id=? AND case_id=? AND token_hash=?
                  AND purpose='CUSTOMER' AND NOT revoked AND expires_at>clock_timestamp() AND last_fact IS NOT NULL
                """,(r,n)->CustomerConversation.Topic.valueOf(r.getString(1)),tenant,row.id(),scope)
                .stream().findFirst().orElse(null);
    }

    void rememberFact(Case row,String scope,CustomerConversation.Topic topic) {
        if(jdbc.update("""
                UPDATE participant_session SET last_fact=? WHERE tenant_id=? AND case_id=? AND token_hash=?
                  AND purpose='CUSTOMER' AND NOT revoked AND expires_at>clock_timestamp()
                """,topic.name(),tenant,row.id(),scope)!=1)throw new Reschedule.Missing();
    }

    void replyReceived(Case row) {
        jdbc.update("UPDATE ndr_case SET replied_at=coalesce(replied_at,clock_timestamp()), due_at=NULL WHERE tenant_id=? AND id=?",tenant,row.id());
    }

    void language(Case row, Language language) {
        jdbc.update("UPDATE ndr_case SET language=?,clarifications=0 WHERE tenant_id=? AND id=?",language.name(),tenant,row.id());
    }

    void clarify(Case row) {
        jdbc.update("UPDATE ndr_case SET clarifications=least(clarifications+1,2) WHERE tenant_id=? AND id=?",tenant,row.id());
    }

    boolean opened(Case row, int reminderMinutes) {
        return jdbc.update("""
                UPDATE ndr_case SET opened_at=clock_timestamp(),due_at=CASE WHEN replied_at IS NULL
                  THEN clock_timestamp()+?*interval '1 minute' ELSE NULL END
                WHERE tenant_id=? AND id=? AND opened_at IS NULL
                """,reminderMinutes,tenant,row.id())==1;
    }

    void suppress(Case row) {
        if (row.contact() == null) {
            return;
        }
        jdbc.update("UPDATE contact_guard SET suppressed=true WHERE tenant_id=? AND id=?",tenant,row.contact());
        jdbc.update("""
                UPDATE shipment_action a SET state='CANCELLED', reason='STOP'
                FROM shipment s WHERE (a.tenant_id,a.shipment_id)=(s.tenant_id,s.id)
                  AND s.tenant_id=? AND s.contact_id=? AND a.state='PENDING'
                """,tenant,row.contact());
        jdbc.update("""
                UPDATE ndr_case c SET due_at=NULL,address_draft_ciphertext=NULL,recap_scope=NULL FROM shipment s
                WHERE (s.tenant_id,s.id)=(c.tenant_id,c.shipment_id) AND s.tenant_id=? AND s.contact_id=?
                """,tenant,row.contact());
        jdbc.update("""
                INSERT INTO opt_out_obligation(tenant_id,shipment_id,id)
                SELECT tenant_id,id,gen_random_uuid() FROM shipment WHERE tenant_id=? AND contact_id=?
                ON CONFLICT DO NOTHING
                """,tenant,row.contact());
    }

    void claim(Case row) {
        jdbc.update("UPDATE ndr_case SET owner_epoch=owner_epoch+1,due_at=NULL,address_draft_ciphertext=NULL,recap_scope=NULL WHERE tenant_id=? AND id=?",tenant,row.id());
        cancelPending(row.id(),"TAKEOVER");
    }

    private void cancelPending(UUID id,String reason) {
        jdbc.update("""
                UPDATE shipment_action SET state='CANCELLED',reason=? WHERE tenant_id=? AND case_id=? AND state='PENDING'
                """,reason,tenant,id);
    }

    boolean conflicting(Case row,ActionChoice.Kind kind) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM shipment_action
                    WHERE tenant_id=? AND shipment_id=?
                      AND (state IN ('PENDING','SENDING','HELD','INCIDENT')
                       OR (case_id=? AND state='VERIFIED' AND (kind=? OR kind IN ('REATTEMPT','RTO')))))
                """,Boolean.class,tenant,row.shipment(),row.id(),kind.name()));
    }

    UUID intent(Case row, StoredChoice stored, UUID command,String consentScope) {
        UUID id=UUID.randomUUID();
        var choice=stored.value();
        String body=choice.body();
        boolean address=choice.kind()==ActionChoice.Kind.ADDRESS;
        int count=jdbc.update("""
                INSERT INTO shipment_action(tenant_id,id,case_id,shipment_id,revision,owner_epoch,consent_command,
                                            state,reason,canonical_body,body_sha256,kind,policy_version,consent_scope)
                VALUES (?,?,?,?,?,?,?,'PENDING','CONFIRMED',?,?,?,?,?) ON CONFLICT DO NOTHING
                """,tenant,id,row.id(),row.shipment(),row.revision(),row.epoch(),command,
                address?protectedData.encrypt(body,actionBinding(id)):body,
                address?protectedData.digest(body):EvidenceDigest.sha256(body),choice.kind().name(),stored.policyVersion(),consentScope);
        return count==1?id:null;
    }

    String wireBody(Action action) {
        return action.kind()==ActionChoice.Kind.ADDRESS
                ?protectedData.decrypt(action.body(),actionBinding(action.id())):action.body();
    }

    Action latest(UUID caseId) {
        return jdbc.query("""
                SELECT id,revision,owner_epoch,state,reason,canonical_body,before_count,before_sha256,verified_at,evidence_count,kind,policy_version,consent_scope
                FROM shipment_action WHERE tenant_id=? AND case_id=? ORDER BY revision DESC LIMIT 1
                """,CaseStore::action,tenant,caseId).stream().findFirst().orElse(null);
    }

    Action lockAction(UUID caseId, UUID actionId) {
        return jdbc.queryForObject("""
                SELECT id,revision,owner_epoch,state,reason,canonical_body,before_count,before_sha256,verified_at,evidence_count,kind,policy_version,consent_scope
                FROM shipment_action WHERE tenant_id=? AND case_id=? AND id=? FOR UPDATE
                """,CaseStore::action,tenant,caseId,actionId);
    }

    private static Action action(java.sql.ResultSet r,int n) throws java.sql.SQLException {
        return new Action(r.getObject(1,UUID.class),r.getInt(2),r.getInt(3),r.getString(4),r.getString(5),
                r.getString(6),r.getObject(7,Integer.class),r.getString(8),r.getObject(9,OffsetDateTime.class),
                r.getObject(10,Integer.class),ActionChoice.Kind.valueOf(r.getString(11)),r.getInt(12),r.getString(13));
    }

    void sending(Action action,int count,String digest,UUID permit) {
        int changed=jdbc.update("""
                UPDATE shipment_action SET state='SENDING',reason='POSSIBLE_SEND',send_reserved_at=clock_timestamp(),
                  before_count=?,before_sha256=?,launch_token=? WHERE tenant_id=? AND id=? AND state='PENDING'
                """,count,digest,permit,tenant,action.id());
        if(changed!=1) throw new Reschedule.Conflict();
    }

    void transition(Action action,String state,String reason) {
        jdbc.update("UPDATE shipment_action SET state=?,reason=? WHERE tenant_id=? AND id=?",state,reason,tenant,action.id());
    }

    boolean claimRead(Action action,UUID token) {
        return jdbc.update("""
                UPDATE shipment_action SET read_token=?,read_until=clock_timestamp()+interval '30 seconds'
                WHERE tenant_id=? AND id=? AND (read_until IS NULL OR read_until < clock_timestamp())
                  AND (state='HELD' OR (state='SENDING' AND send_reserved_at<clock_timestamp()-interval '15 seconds'))
                """,token,tenant,action.id())==1;
    }

    boolean finishRead(Action action,UUID token,String state,String reason,Integer count,String digest) {
        return jdbc.update("""
                UPDATE shipment_action SET read_token=NULL,read_until=NULL,state=?,reason=?,evidence_count=?,after_sha256=?,
                     verified_at=CASE WHEN ?='VERIFIED' THEN clock_timestamp() ELSE NULL END
                WHERE tenant_id=? AND id=? AND read_token=? AND read_until>=clock_timestamp()
                """,state,reason,count,digest,state,tenant,action.id(),token)==1;
    }

    String syncState(Case row) {
        return jdbc.query("SELECT state FROM opt_out_obligation WHERE tenant_id=? AND shipment_id=?",
                (r,n)->r.getString(1),tenant,row.shipment()).stream().findFirst().orElse("NOT_REQUIRED");
    }

    void event(UUID id,UUID command,String event,int revision) {
        jdbc.update("""
                INSERT INTO case_timeline(tenant_id,case_id,command_id,event,revision) VALUES (?,?,?,?,?)
                """,tenant,id,command,event,revision);
    }

    List<Event> timeline(UUID id) {
        return jdbc.query("""
                SELECT sequence,event,revision,recorded_at FROM case_timeline
                WHERE tenant_id=? AND case_id=? ORDER BY sequence DESC LIMIT 100
                """,(r,n)->new Event(r.getLong(1),r.getString(2),r.getInt(3),r.getObject(4,OffsetDateTime.class)),tenant,id);
    }

    List<Revision> revisions(UUID id) {
        return jdbc.query("""
                SELECT c.revision,c.kind,c.delivery_date,c.slot,c.policy_version,a.state,a.consent_at,a.verified_at
                FROM schedule_choice c LEFT JOIN shipment_action a
                  ON (a.tenant_id,a.case_id,a.revision)=(c.tenant_id,c.case_id,c.revision)
                WHERE c.tenant_id=? AND c.case_id=? ORDER BY c.revision DESC LIMIT 100
                """,(r,n)->new Revision(r.getInt(1),r.getString(2),r.getObject(3,LocalDate.class),r.getString(4),
                    r.getInt(5),r.getString(6),r.getObject(7,OffsetDateTime.class),r.getObject(8,OffsetDateTime.class)),
                tenant,id);
    }
}
