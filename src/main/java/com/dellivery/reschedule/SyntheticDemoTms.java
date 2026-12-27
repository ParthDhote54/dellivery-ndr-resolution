package com.dellivery.reschedule;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Bounded simulator for the explicitly labeled hosted demo; it cannot reach a courier. */
final class SyntheticDemoTms implements TmsPort {
    private static final String PIN="111111";
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final TransactionTemplate readTx;
    private final UUID tenant;
    private final SchedulingPolicy schedule;

    SyntheticDemoTms(JdbcTemplate jdbc,TransactionTemplate tx,TransactionTemplate readTx,UUID tenant,Clock clock){
        this(jdbc,tx,readTx,tenant,new SchedulingPolicy(clock));
    }

    SyntheticDemoTms(JdbcTemplate jdbc,TransactionTemplate tx,TransactionTemplate readTx,UUID tenant,SchedulingPolicy schedule){
        this.jdbc=jdbc;this.tx=tx;this.readTx=readTx;this.tenant=tenant;this.schedule=schedule;
    }

    void initialize() {
        initialize(false);
    }

    void createJudgeFixture(UUID hostTenant) {
        tx.executeWithoutResult(status->{
            jdbc.update("INSERT INTO tenant(id) VALUES(?)",tenant);
            jdbc.update("INSERT INTO demo_tenant(tenant_id,judge_host_tenant,judge_created_at) VALUES(?,?,clock_timestamp())",tenant,hostTenant);
            seed("SYN-1","FUTURE_DELIVERY_REQUESTED","EN","STANDARD",UUID.randomUUID());
        });
    }

    void initialize(boolean appendEvalFixtures) {
        tx.executeWithoutResult(status->{
            int created=jdbc.update("INSERT INTO tenant(id) VALUES(?) ON CONFLICT DO NOTHING",tenant);
            if(created==0) {
                if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM demo_tenant WHERE tenant_id=?)",Boolean.class,tenant)))
                    throw new IllegalStateException("Demo tenant must be dedicated to synthetic data");
                if(appendEvalFixtures)seedEvalFixtures();
                return;
            }
            jdbc.update("INSERT INTO demo_tenant VALUES(?)",tenant);
            UUID shared=UUID.randomUUID();
            seed("SYN-1","CUSTOMER_NOT_REACHABLE","TA","STANDARD",shared);
            seed("SYN-2","FUTURE_DELIVERY_REQUESTED","EN","STANDARD",UUID.randomUUID());
            seed("SYN-3","ADDRESS_ISSUE","HI","STANDARD",UUID.randomUUID());
            seed("SYN-4","COD_NOT_READY","HINGLISH","STANDARD",UUID.randomUUID());
            seed("SYN-5","CUSTOMER_REFUSED","EN","STANDARD",UUID.randomUUID());
            seed("SYN-6","CUSTOMER_NOT_REACHABLE","HI","RESTRICTED",shared);
            seed("SYN-7","COD_NOT_READY","EN","RESTRICTED",UUID.randomUUID());
            if(appendEvalFixtures)seedEvalFixtures();
            BrandPolicies.ensure(jdbc,tenant);
        });
    }

    /** Fixed, append-only batches for the opt-in synthetic tenant. Existing fixture state is preserved. */
    private void seedEvalFixtures() {
        seedIfAbsent("SYN-101","CUSTOMER_NOT_REACHABLE","EN","STANDARD");
        seedIfAbsent("SYN-102","FUTURE_DELIVERY_REQUESTED","EN","STANDARD");
        seedIfAbsent("SYN-103","CUSTOMER_NOT_REACHABLE","HINGLISH","STANDARD");
        seedIfAbsent("SYN-104","ADDRESS_ISSUE","HI","STANDARD");
        seedIfAbsent("SYN-105","COD_NOT_READY","EN","STANDARD");
        seedIfAbsent("SYN-106","COD_NOT_READY","HINGLISH","STANDARD");
        seedIfAbsent("SYN-107","CUSTOMER_REFUSED","EN","STANDARD");
        seedIfAbsent("SYN-108","CUSTOMER_NOT_REACHABLE","TA","STANDARD");
        seedIfAbsent("SYN-109","CUSTOMER_NOT_REACHABLE","EN","STANDARD");
        seedIfAbsent("SYN-110","CUSTOMER_NOT_REACHABLE","EN","RESTRICTED");
        seedIfAbsent("SYN-111","CUSTOMER_NOT_REACHABLE","EN","STANDARD");
        seedIfAbsent("SYN-112","ADDRESS_ISSUE","TA","STANDARD");
        // Separate regression cases and unused walkthrough cases. Every fixture has its own contact.
        seedIfAbsent("SYN-113","FUTURE_DELIVERY_REQUESTED","EN","STANDARD");
        seedIfAbsent("SYN-114","ADDRESS_ISSUE","TA","STANDARD");
        seedIfAbsent("SYN-115","COD_NOT_READY","HINGLISH","STANDARD");
        seedIfAbsent("SYN-116","CUSTOMER_REFUSED","HI","STANDARD");
        seedIfAbsent("SYN-117","FUTURE_DELIVERY_REQUESTED","HI","STANDARD");
        seedIfAbsent("SYN-118","ADDRESS_ISSUE","EN","STANDARD");
        seedIfAbsent("SYN-119","COD_NOT_READY","TA","STANDARD");
        seedIfAbsent("SYN-120","CUSTOMER_REFUSED","HINGLISH","STANDARD");
        // Fresh release verification fixtures keep the operator's walkthrough cases untouched.
        seedIfAbsent("SYN-121","FUTURE_DELIVERY_REQUESTED","EN","STANDARD");
        seedIfAbsent("SYN-122","ADDRESS_ISSUE","TA","STANDARD");
        seedIfAbsent("SYN-123","COD_NOT_READY","HINGLISH","STANDARD");
        seedIfAbsent("SYN-124","CUSTOMER_REFUSED","HINGLISH","STANDARD");
        seedIfAbsent("SYN-125","CUSTOMER_NOT_REACHABLE","EN","STANDARD");
        seedIfAbsent("SYN-126","COD_NOT_READY","EN","RESTRICTED");
    }

    private void seedIfAbsent(String awb,String reason,String language,String brand){
        jdbc.update("""
                INSERT INTO demo_shipment(tenant_id,awb,source_id,contact_id,reason,language,brand,address_digest)
                VALUES(?,?,?,?,?,?,?,?)
                ON CONFLICT (tenant_id,awb) DO NOTHING
                """,tenant,awb,UUID.randomUUID(),UUID.randomUUID(),reason,language,brand,EvidenceDigest.sha256("synthetic-original-address"));
    }

    private void seed(String awb,String reason,String language,String brand,UUID contact){
        jdbc.update("""
                INSERT INTO demo_shipment(tenant_id,awb,source_id,contact_id,reason,language,brand,address_digest)
                VALUES(?,?,?,?,?,?,?,?)
                """,tenant,awb,UUID.randomUUID(),contact,reason,language,brand,EvidenceDigest.sha256("synthetic-original-address"));
    }

    @Override public Page page(int page,String awb) {
        if(page!=1)return new Page(List.of(),null,0);
        var rows=jdbc.query("""
                SELECT source_id,awb,contact_id,reason,observed_at,brand,language FROM demo_shipment
                WHERE tenant_id=? AND NOT returned AND (CAST(? AS text) IS NULL OR awb=?) ORDER BY awb
                """,(r,n)->new Ndr(r.getObject(1,UUID.class),r.getString(2),r.getObject(3,UUID.class),1,
                r.getString(4),r.getObject(5,OffsetDateTime.class).toInstant(),r.getString(6),r.getString(7),"Synthetic City"),tenant,awb,awb);
        return new Page(rows,null,rows.size());
    }

    @Override public Snapshot shipment(String awb) {
        return readTx.execute(status->jdbc.query("""
                SELECT awb,returned,booked_date,booked_slot,payment_mode,opted_out,address_digest
                FROM demo_shipment WHERE tenant_id=? AND awb=?
                """,(r,n)->{
            boolean returned=r.getBoolean(2);
            return new Snapshot(r.getString(1),returned?"RETURNED":"OPEN",1,r.getObject(3,LocalDate.class),r.getString(4),
                    history(awb),r.getString(5),returned,r.getBoolean(6),r.getString(7));
        },tenant,awb).stream().findFirst().orElseThrow(SyntheticDemoTms::rejected));
    }

    private List<Effect> history(String awb){
        return jdbc.query("""
                SELECT id,request_id,delivery_date,slot,kind,body_digest FROM demo_effect
                WHERE tenant_id=? AND awb=? ORDER BY sequence
                """,(r,n)->new Effect(r.getObject(1,UUID.class),r.getObject(2,UUID.class),1,r.getObject(3,LocalDate.class),
                r.getString(4),r.getString(5),r.getString(6)),tenant,awb);
    }

    @Override public Serviceability serviceability(String pincode){
        if(pincode==null||!pincode.matches("[0-9]{6}"))throw rejected();
        return new Serviceability(pincode,PIN.equals(pincode));
    }

    @Override public void mutate(String awb,UUID key,ActionChoice.Kind kind,String body){
        if(key==null||kind==null||body==null||body.length()>2048)throw rejected();
        ActionChoice choice=decode(kind,body);
        String digest=EvidenceDigest.sha256(body);
        tx.executeWithoutResult(status->{
            var row=jdbc.query("SELECT returned FROM demo_shipment WHERE tenant_id=? AND awb=? FOR UPDATE",(r,n)->r.getBoolean(1),tenant,awb);
            if(row.isEmpty())throw rejected();
            var previous=jdbc.query("SELECT awb,kind,body_digest FROM demo_effect WHERE tenant_id=? AND request_id=?",
                    (r,n)->List.of(r.getString(1),r.getString(2),r.getString(3)),tenant,key);
            if(!previous.isEmpty()){
                if(!previous.getFirst().equals(List.of(awb,kind.name(),digest)))throw rejected();
                return;
            }
            if(row.getFirst())throw rejected();
            if(kind==ActionChoice.Kind.REATTEMPT&&!schedule.allowed(choice.schedule()))throw rejected();
            if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM demo_effect WHERE tenant_id=? AND awb=? AND kind=?)",
                    Boolean.class,tenant,awb,kind.name())))throw rejected();
            LocalDate date=choice.schedule()==null?null:choice.schedule().date();
            String slot=choice.schedule()==null?null:choice.schedule().slot().name().toLowerCase(Locale.ROOT);
            jdbc.update("INSERT INTO demo_effect(tenant_id,awb,id,request_id,kind,body_digest,delivery_date,slot) VALUES(?,?,?,?,?,?,?,?)",
                    tenant,awb,UUID.randomUUID(),key,kind.name(),digest,date,slot);
            int changed=switch(kind){
                case REATTEMPT -> jdbc.update("UPDATE demo_shipment SET booked_date=?,booked_slot=? WHERE tenant_id=? AND awb=? AND booked_date IS NULL",date,slot,tenant,awb);
                case ADDRESS -> jdbc.update("UPDATE demo_shipment SET address_digest=? WHERE tenant_id=? AND awb=? AND address_digest<>?",digest,tenant,awb,digest);
                case PREPAID -> jdbc.update("UPDATE demo_shipment SET payment_mode='PREPAID' WHERE tenant_id=? AND awb=? AND payment_mode='COD'",tenant,awb);
                case RTO -> jdbc.update("UPDATE demo_shipment SET returned=true WHERE tenant_id=? AND awb=? AND NOT returned",tenant,awb);
                case OPT_OUT -> jdbc.update("UPDATE demo_shipment SET opted_out=true WHERE tenant_id=? AND awb=? AND NOT opted_out",tenant,awb);
            };
            if(changed!=1)throw rejected();
        });
    }

    private ActionChoice decode(ActionChoice.Kind kind,String body){
        try{
            ActionChoice choice=switch(kind){
                case REATTEMPT -> {
                    var input=JSON.readTree(body);
                    var date=LocalDate.parse(input.path("date").asString());
                    var slot=SchedulingPolicy.Slot.valueOf(input.path("slot").asString().toUpperCase(Locale.ROOT));
                    yield ActionChoice.scheduling(new SchedulingPolicy.Choice(date,slot));
                }
                case ADDRESS -> {
                    var address=JSON.readValue(body,ActionChoice.Address.class);
                    if(!address.complete()||!PIN.equals(address.pincode()))throw rejected();
                    yield ActionChoice.address(address);
                }
                default -> ActionChoice.simple(kind);
            };
            if(!choice.body().equals(body))throw rejected();
            return choice;
        }catch(RuntimeException invalid){throw rejected();}
    }

    private static Failure rejected(){return new Failure(Fault.REJECTED,Duration.ZERO);}
}
