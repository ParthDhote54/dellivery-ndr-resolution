package com.dellivery.reschedule;

import com.dellivery.DelliveryApplication;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.ConfigurableWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowBreadthIT {
    private static final Clock CLOCK=Clock.fixed(Instant.parse("2026-12-22T03:00:00Z"),ZoneOffset.UTC);
    private static DriverManagerDataSource source;
    private static JdbcTemplate jdbc;
    private static final JsonMapper JSON=JsonMapper.builder().build();

    @BeforeAll static void db() {
        assertThat(System.getenv("DELLIVERY_DB_NAME")).isEqualTo("dellivery_it");
        int port=Integer.parseInt(System.getenv("DELLIVERY_DB_PORT"));
        source=new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:%d/dellivery_slice_it?connectTimeout=2&socketTimeout=5".formatted(port),
                "dellivery",System.getenv("DELLIVERY_DB_PASSWORD"));
        Flyway.configure().dataSource(source).cleanDisabled(true).load().migrate();
        jdbc=new JdbcTemplate(source);
    }

    @Test void addressRequiresExactConsentPinAndProtectedStorage() throws Exception {
        try(var fixture=new Fixture("ADDRESS_ISSUE","STANDARD","HI")){
            String first="address SYNTHETIC_LINE_ONE | SYNTHETIC_LANDMARK | SYNTHETIC_CITY | 111111";
            String second="address SYNTHETIC_LINE_TWO | SYNTHETIC_LANDMARK | SYNTHETIC_CITY | 222222";
            assertThat(fixture.turn(first).message()).contains("SYNTHETIC_LINE_ONE");
            assertThat(fixture.turn(second).revision()).isEqualTo(2);
            assertThat(fixture.turn("confirm 1 address").status()).isEqualTo("CLARIFY");
            assertThat(fixture.fake.posts.get()).isZero();
            fixture.fake.serviceable=false;
            assertThat(fixture.turn("confirm 2 address").status()).isEqualTo("REJECTED");
            assertThat(fixture.workflow.view(fixture.id).reason()).isEqualTo("PIN_NOT_SERVICEABLE");
            assertThat(fixture.fake.posts.get()).isZero();
            assertThat(fixture.turn(second).revision()).isEqualTo(3);
            fixture.fake.serviceable=true;
            fixture.fake.malformedPin=true;
            assertThat(fixture.turn("confirm 3 address").status()).isEqualTo("REJECTED");
            assertThat(fixture.workflow.view(fixture.id).reason()).isEqualTo("PIN_LOOKUP_UNPROVED");
            assertThat(fixture.fake.posts.get()).isZero();
            fixture.fake.malformedPin=false;
            assertThat(fixture.turn(second).revision()).isEqualTo(4);
            assertThat(fixture.turn("confirm 4 address").status()).isEqualTo("VERIFIED");
            var remote=fixture.fake.independentHistory("SYN-91");
            assertThat(remote).hasSize(1);
            assertThat(remote.getFirst().kind()).isEqualTo("ADDRESS");
            assertThat(fixture.fake.independentBody(remote.getFirst().request())).contains("222222","SYNTHETIC_LINE_TWO");
            String protectedRows=jdbc.queryForObject("""
                    SELECT string_agg(canonical_body,',') FROM shipment_action WHERE tenant_id=?
                    """,String.class,fixture.tenant);
            assertThat(protectedRows).doesNotContain("SYNTHETIC_LINE","SYNTHETIC_LANDMARK","222222");
            assertThat(JSON.writeValueAsString(fixture.workflow.view(fixture.id))).doesNotContain("SYNTHETIC_LINE","222222");
            assertThat(fixture.turn("confirm 4 address").status()).isEqualTo("VERIFIED");
            assertThat(fixture.fake.posts.get()).isEqualTo(1);
            // The address change did not create a booking. A separately confirmed choice may do so.
            assertThat(fixture.turn("2026-12-23 शाम").revision()).isEqualTo(5);
            assertThat(fixture.fake.posts.get()).isEqualTo(1);
            assertThat(fixture.turn("confirm 5 2026-12-23 evening").status()).isEqualTo("VERIFIED");
            assertThat(fixture.fake.independentHistory("SYN-91").stream().map(TmsPort.Effect::kind))
                    .containsExactly("ADDRESS","REATTEMPT");
            assertThat(fixture.fake.posts.get()).isEqualTo(2);
        }
    }

    @Test void prepaidReturnAndLostOptOutIndependentEffects() throws Exception {
        try(var prepaid=new Fixture("COD_NOT_READY","STANDARD","HINGLISH");
            var refusal=new Fixture("CUSTOMER_REFUSED","STANDARD","TA")){
            assertThat(prepaid.turn("online pay").status()).isEqualTo("RECAP");
            assertThat(prepaid.fake.posts.get()).isZero();
            assertThat(prepaid.turn("confirm 1 prepaid").status()).isEqualTo("VERIFIED");
            assertThat(prepaid.fake.independentHistory("SYN-91")).singleElement().satisfies(e->assertThat(e.kind()).isEqualTo("PREPAID"));
            assertThat(refusal.turn("not sure").status()).isEqualTo("CLARIFY");
            assertThat(refusal.turn("வேண்டாம்").message()).contains("திருப்பி");
            assertThat(refusal.turn("confirm 1 rto").status()).isEqualTo("VERIFIED");
            assertThat(refusal.fake.independentHistory("SYN-91")).singleElement().satisfies(e->assertThat(e.kind()).isEqualTo("RTO"));
            assertThat(prepaid.turn("message mat karo")).isNull();
            prepaid.fake.fault=ScriptedTms.WriteFault.COMMIT_AND_DROP;
            assertThat(prepaid.optOut.sync(prepaid.id)).isEqualTo("HELD");
            assertThat(prepaid.workflow.view(prepaid.id).contactState()).isEqualTo("SUPPRESSED");
            assertThat(prepaid.optOut.sync(prepaid.id)).isEqualTo("VERIFIED");
            assertThat(prepaid.fake.posts.get()).isEqualTo(2);
            assertThat(prepaid.fake.independentHistory("SYN-91").stream().map(TmsPort.Effect::kind)).containsExactly("PREPAID","OPT_OUT");
        }
    }

    @Test void twoBrandsAndPolicyVersionRestrictDispatch() throws Exception {
        try(var standard=new Fixture("COD_NOT_READY","STANDARD","EN");
            var restricted=new Fixture("COD_NOT_READY","RESTRICTED","EN")){
            assertThat(standard.workflow.open(standard.id)).contains("Would you like to pay online");
            assertThat(restricted.workflow.open(restricted.id)).contains("Online payment is unavailable");
            assertThat(standard.turn("prepaid").status()).isEqualTo("RECAP");
            assertThat(restricted.turn("prepaid").message()).contains("Online payment is unavailable");
            assertThat(restricted.turn("I do not have cash").message()).contains("Online payment is unavailable");
            standard.tx.executeWithoutResult(s->standard.store.policies.narrow("STANDARD",1,java.util.List.of("REATTEMPT"),
                    java.util.List.of("EN"),"FORMAL"));
            assertThat(standard.turn("confirm 1 prepaid").status()).isEqualTo("CLARIFY");
            assertThat(standard.fake.posts.get()).isZero();assertThat(restricted.fake.posts.get()).isZero();
            assertThatThrownBy(()->standard.tx.executeWithoutResult(s->standard.store.policies.narrow("STANDARD",1,
                    java.util.List.of("PREPAID"),java.util.List.of("EN"),"FORMAL"))).isInstanceOf(Reschedule.Conflict.class);
        }
    }

    @Test void reminderExactlyOnceThenHandoffAndReplyCancels() throws Exception {
        try(var silence=new Fixture("CUSTOMER_NOT_REACHABLE","STANDARD","EN");
            var replied=new Fixture("FUTURE_DELIVERY_REQUESTED","STANDARD","EN")){
            assertThat(silence.workflow.open(silence.id)).isNotNull();
            assertThat(silence.workflow.open(silence.id)).isNotNull();
            jdbc.update("""
                    UPDATE ndr_case SET opened_at=clock_timestamp()-interval '31 minutes',due_at=clock_timestamp()-interval '1 second'
                    WHERE tenant_id=? AND id=?
                    """,silence.tenant,silence.id);
            silence.reminders.processDue(silence.id);
            silence.reminders.processDue(silence.id);
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM case_timeline WHERE tenant_id=? AND event='REMINDER_ACCEPTED_SYNTHETIC'
                    """,Integer.class,silence.tenant)).isEqualTo(1);
            jdbc.update("UPDATE ndr_case SET due_at=clock_timestamp()-interval '1 second' WHERE tenant_id=? AND id=?",silence.tenant,silence.id);
            silence.reminders.processDue(silence.id);
            assertThat(silence.workflow.view(silence.id).owner()).isEqualTo("HUMAN");
            silence.workflow.humanQuestion(silence.id,UUID.randomUUID(),1,0);
            assertThat(silence.workflow.customer(silence.id).opening()).contains("delivery window");
            assertThatThrownBy(()->silence.workflow.humanQuestion(silence.id,UUID.randomUUID(),1,0)).isInstanceOf(Reschedule.Conflict.class);
            assertThat(silence.turn("STOP")).isNull();
            assertThatThrownBy(()->silence.workflow.humanQuestion(silence.id,UUID.randomUUID(),1,0)).isInstanceOf(Reschedule.Conflict.class);
            assertThat(replied.workflow.open(replied.id)).isNotNull();
            replied.turn("tomorrow morning");
            assertThat(jdbc.queryForObject("SELECT due_at IS NULL FROM ndr_case WHERE tenant_id=? AND id=?",Boolean.class,replied.tenant,replied.id)).isTrue();
        }
    }

    @Test void exactEvaluatorAndCustomerScope() throws Exception {
        try(var fake=new ScriptedTms(0);var http=HttpClient.newHttpClient()){
            fake.add("SYN-91",1,UUID.randomUUID(),"FUTURE_DELIVERY_REQUESTED","STANDARD","TA");
            fake.add("SYN-92",1,UUID.randomUUID(),"FUTURE_DELIVERY_REQUESTED","STANDARD","EN");
            fake.add("SYN-93",1,UUID.randomUUID(),"FUTURE_DELIVERY_REQUESTED","STANDARD","HI");
            fake.add("SYN-94",1,UUID.randomUUID(),"FUTURE_DELIVERY_REQUESTED","STANDARD","HINGLISH");
            UUID tenant=UUID.randomUUID();String grant=UUID.randomUUID().toString();
            try(var app=(ConfigurableWebServerApplicationContext)new SpringApplicationBuilder(DelliveryApplication.class)
                    .profiles("local").run("--server.port=0","--dellivery.database.name=dellivery_slice_it",
                            "--dellivery.controlled.enabled=true","--dellivery.controlled.evaluator-enabled=true",
                            "--dellivery.controlled.tenant="+tenant,"--dellivery.controlled.origin="+fake.origin(),
                            "--dellivery.controlled.tms-key="+fake.key(),"--dellivery.controlled.command-grant="+grant)){
                int port=app.getWebServer().getPort();
                var wrong=post(http,port,"/api/eval/conversations","",null,java.util.Map.of("awb","SYN-91","tms_api_key","invalid"));
                assertThat(wrong.statusCode()).isEqualTo(403);
                assertThat(wrong.body()).doesNotContain(fake.key());
                assertThat(fake.reads.get()).isZero();
                assertThat(fake.posts.get()).isZero();
                var malformed=post(http,port,"/api/eval/conversations","",null,java.util.Map.of("awb","wrong-format","tms_api_key",fake.key()));
                assertThat(malformed.statusCode()).isEqualTo(403);
                assertThat(fake.reads.get()).isZero();
                var start=post(http,port,"/api/eval/conversations","",null,java.util.Map.of("awb","SYN-91","tms_api_key",fake.key()));
                assertThat(start.statusCode()).isEqualTo(200);
                var data=JSON.readTree(start.body());assertThat(data.size()).isEqualTo(2);
                String ref=data.path("conversation_id").asString();assertThat(ref).hasSize(43);
                assertThat(data.path("messages").size()).isEqualTo(1);
                assertThat(data.path("messages").get(0).size()).isEqualTo(1);
                assertThat(start.body()).doesNotContain(fake.key());
                assertThat(data.path("messages").get(0).path("text").asString()).contains("விநியோக");
                var repeated=post(http,port,"/api/eval/conversations","",null,java.util.Map.of("awb","SYN-91","tms_api_key",fake.key()));
                assertThat(repeated.statusCode()).isEqualTo(200);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM case_timeline WHERE tenant_id=? AND event='OPENING_ACCEPTED_SYNTHETIC'",
                        Integer.class,tenant)).isEqualTo(1);
                UUID caseId=jdbc.queryForObject("SELECT id FROM ndr_case WHERE tenant_id=?",UUID.class,tenant);
                var session=post(http,port,"/local/cases/"+caseId+"/customer-session","X-Dellivery-Grant",grant,java.util.Map.of());
                assertThat(session.statusCode()).isEqualTo(200);
                String participant=JSON.readTree(session.body()).get("token").asString();
                assertThat(post(http,port,"/customer/turns","X-Dellivery-Customer",ref,
                        java.util.Map.of("commandId",UUID.randomUUID(),"text","yes")).statusCode()).isEqualTo(403);
                assertThat(post(http,port,"/api/eval/conversations/"+participant+"/messages","",null,
                        java.util.Map.of("text","yes")).statusCode()).isEqualTo(404);
                String path="/api/eval/conversations/"+ref+"/messages";
                int beforeInvalidTurn=fake.reads.get();
                assertThat(post(http,port,path,"",null,java.util.Map.of("text","x".repeat(501))).statusCode()).isEqualTo(400);
                assertThat(fake.reads.get()).isEqualTo(beforeInvalidTurn);
                var day=LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(1);
                if(day.getDayOfWeek()==java.time.DayOfWeek.SUNDAY)day=day.plusDays(1);
                assertThat(post(http,port,path,"",null,java.util.Map.of("text",day+" morning")).statusCode()).isEqualTo(200);
                assertThat(post(http,port,path,"",null,java.util.Map.of("text","மாலை")).statusCode()).isEqualTo(200);
                assertThat(fake.posts.get()).isZero();
                assertThat(post(http,port,path,"",null,java.util.Map.of("text","confirm 1 "+day+" morning")).statusCode()).isEqualTo(200);
                var confirm=post(http,port,path,"",null,java.util.Map.of("text","confirm 2 "+day+" evening"));
                assertThat(confirm.statusCode()).isEqualTo(200);
                var confirmed=JSON.readTree(confirm.body());
                assertThat(confirmed.size()).isEqualTo(1);
                assertThat(confirmed.path("messages").size()).isEqualTo(1);
                assertThat(confirmed.path("messages").get(0).size()).isEqualTo(1);
                assertThat(confirmed.path("messages").get(0).path("text").asString()).contains("பதிவு");
                assertThat(fake.independentHistory("SYN-91")).singleElement().satisfies(e->assertThat(e.slot()).isEqualTo("evening"));
                assertThat(post(http,port,path,"",null,java.util.Map.of("text","confirm 2 "+day+" evening")).statusCode()).isEqualTo(200);
                assertThat(fake.posts.get()).isEqualTo(1);
                assertThat(post(http,port,path,"",null,java.util.Map.of("text","STOP")).body()).isEqualTo("{\"messages\":[]}");
                var afterStop=post(http,port,path,"",null,java.util.Map.of("text","confirm 2 "+day+" evening"));
                assertThat(afterStop.statusCode()).isEqualTo(200);
                assertThat(afterStop.body()).isEqualTo("{\"messages\":[]}");
                assertThat(fake.posts.get()).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM opt_out_obligation WHERE tenant_id=? AND state='PENDING'",Integer.class,tenant))
                        .isEqualTo(1);
                jdbc.update("UPDATE participant_session SET expires_at=clock_timestamp()-interval '1 second' WHERE tenant_id=?",tenant);
                assertThat(post(http,port,path,"",null,java.util.Map.of("text","yes")).statusCode()).isEqualTo(404);
                var openings=java.util.Map.of("SYN-92","Choose an available day","SYN-93","उपलब्ध तारीख","SYN-94","available date aur time");
                for(var fixture:openings.entrySet()){
                    var localized=post(http,port,"/api/eval/conversations","",null,
                            java.util.Map.of("awb",fixture.getKey(),"tms_api_key",fake.key()));
                    assertThat(localized.statusCode()).isEqualTo(200);
                    assertThat(JSON.readTree(localized.body()).path("messages").get(0).path("text").asString()).contains(fixture.getValue());
                }
                assertThat(fake.posts.get()).isEqualTo(1);
            }
        }
    }

    @Test void evaluatorLostReplyCannotReturnSuccessAndNoRetry() throws Exception {
        try(var fake=new ScriptedTms(0);var http=HttpClient.newHttpClient()){
            fake.add("SYN-91",1,UUID.randomUUID(),"CUSTOMER_NOT_REACHABLE","STANDARD","EN");
            UUID tenant=UUID.randomUUID();
            try(var app=(ConfigurableWebServerApplicationContext)new SpringApplicationBuilder(DelliveryApplication.class)
                    .profiles("local").run("--server.port=0","--dellivery.database.name=dellivery_slice_it",
                            "--dellivery.controlled.enabled=true","--dellivery.controlled.evaluator-enabled=true",
                            "--dellivery.controlled.tenant="+tenant,"--dellivery.controlled.origin="+fake.origin(),
                            "--dellivery.controlled.tms-key="+fake.key(),"--dellivery.controlled.command-grant="+UUID.randomUUID())){
                int port=app.getWebServer().getPort();
                var start=post(http,port,"/api/eval/conversations","",null,java.util.Map.of("awb","SYN-91","tms_api_key",fake.key()));
                assertThat(start.statusCode()).isEqualTo(200);
                String path="/api/eval/conversations/"+JSON.readTree(start.body()).get("conversation_id").asString()+"/messages";
                LocalDate tomorrow=LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(1);
                LocalDate day=tomorrow.getDayOfWeek()==java.time.DayOfWeek.SUNDAY?tomorrow.plusDays(1):tomorrow;
                post(http,port,path,"",null,java.util.Map.of("text",day+" evening"));
                fake.fault=ScriptedTms.WriteFault.COMMIT_AND_DROP;
                assertThat(post(http,port,path,"",null,java.util.Map.of("text","confirm 1 "+day+" evening")).statusCode()).isEqualTo(409);
                assertThat(post(http,port,path,"",null,java.util.Map.of("text","confirm 1 "+day+" evening")).statusCode()).isEqualTo(409);
                assertThat(fake.posts.get()).isEqualTo(1);
                assertThat(fake.independentHistory("SYN-91")).hasSize(1);
            }
        }
    }

    @Test void independentFeedAndInteractiveCallersBothProgress() throws Exception {
        try(var fixture=new Fixture("CUSTOMER_NOT_REACHABLE","STANDARD","EN");
            var threads=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()){
            var first=new PostgresBudget(jdbc,fixture.tx,fixture.tenant,EvidenceDigest.sha256(fixture.fake.key()));
            var second=new PostgresBudget(jdbc,new TransactionTemplate(new DataSourceTransactionManager(source)),fixture.tenant,
                    EvidenceDigest.sha256(fixture.fake.key()));
            var started=new java.util.concurrent.CountDownLatch(1);
            var feed=threads.submit(()->{started.await();for(int i=0;i<3;i++)retryRead(()->first.readFeed(()->fixture.client.page(1,null)));return true;});
            var interactive=threads.submit(()->{started.await();for(int i=0;i<3;i++)retryRead(()->second.read(()->fixture.client.shipment("SYN-91")));return true;});
            started.countDown();
            assertThat(feed.get(35,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(interactive.get(35,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(fixture.fake.reads.get()).isEqualTo(7);
            for(int i=1;i<fixture.fake.wireStarts.size();i++)assertThat(fixture.fake.wireStarts.get(i)-fixture.fake.wireStarts.get(i-1))
                    .isGreaterThanOrEqualTo(java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(2450));
        }
    }
    private static void retryRead(Runnable operation) {
        for(int attempt=0;attempt<5;attempt++)try{operation.run();return;}
        catch(PostgresBudget.Busy deferred){if(attempt==4)throw deferred;}
    }

    @Test void illustrativeFiveCaseMetricsKeepDispositionAndBookingDenominators() throws Exception {
        try(var fake=new ScriptedTms(0);var client=new HttpTms(fake.origin(),fake.key(),CLOCK)){
            UUID tenant=UUID.randomUUID();
            jdbc.update("INSERT INTO tenant(id) VALUES(?)",tenant);
            for(int i=1;i<=5;i++)fake.add("SYN-"+i,1,UUID.randomUUID(),
                    i==2?"CUSTOMER_REFUSED":"CUSTOMER_NOT_REACHABLE","STANDARD","EN");
            var tx=new TransactionTemplate(new DataSourceTransactionManager(source));
            var budget=new PostgresBudget(jdbc,tx,tenant,EvidenceDigest.sha256(fake.key()));
            var store=new CaseStore(jdbc,tenant);
            var workflow=new Reschedule(tx,store,new SchedulingPolicy(CLOCK),client,budget);
            var sync=new OptOutSync(jdbc,tx,tenant,store,budget,client);
            var due=new ReminderWork(jdbc,tx,tenant,store,workflow,sync,30,60);
            var intake=new Intake(jdbc,tx,client,budget,tenant);
            assertThat(intake.step(intake.start().id()).seen()).isEqualTo(5);
            var ids=java.util.stream.IntStream.rangeClosed(1,5).mapToObj(i->store.findByAwb("SYN-"+i)).toList();
            for(UUID id:ids)assertThat(workflow.open(id)).isNotNull();
            workflow.turn(ids.get(0),UUID.randomUUID(),"2026-12-23 evening");
            assertThat(workflow.turn(ids.get(0),UUID.randomUUID(),"confirm 1 2026-12-23 evening").status()).isEqualTo("VERIFIED");
            workflow.turn(ids.get(1),UUID.randomUUID(),"return");
            assertThat(workflow.turn(ids.get(1),UUID.randomUUID(),"confirm 1 rto").status()).isEqualTo("VERIFIED");
            assertThat(workflow.turn(ids.get(2),UUID.randomUUID(),"STOP")).isNull();
            jdbc.update("UPDATE ndr_case SET opened_at=clock_timestamp()-interval '61 minutes',due_at=clock_timestamp()-interval '1 second' WHERE tenant_id=? AND id=?",
                    tenant,ids.get(3));
            due.processDue(ids.get(3));
            fake.fault=ScriptedTms.WriteFault.DROP_BEFORE_COMMIT;
            workflow.turn(ids.get(4),UUID.randomUUID(),"2026-12-23 evening");
            assertThat(workflow.turn(ids.get(4),UUID.randomUUID(),"confirm 1 2026-12-23 evening").status()).isEqualTo("HELD");
            // Set the illustrative elapsed durations, rather than presenting runtime fixture timing as pilot performance.
            jdbc.update("""
                    UPDATE ndr_case c SET observed_at=a.verified_at-?*interval '1 minute'
                    FROM shipment_action a WHERE (a.tenant_id,a.case_id)=(c.tenant_id,c.id) AND c.tenant_id=? AND c.id=?
                    """,30,tenant,ids.get(0));
            jdbc.update("""
                    UPDATE ndr_case c SET observed_at=a.verified_at-?*interval '1 minute'
                    FROM shipment_action a WHERE (a.tenant_id,a.case_id)=(c.tenant_id,c.id) AND c.tenant_id=? AND c.id=?
                    """,90,tenant,ids.get(1));
            var result=new Desk(jdbc,tenant).query("","","","","","",0);
            var m=result.metrics();
            assertThat(m.eligible()).isEqualTo(5);assertThat(m.opened()).isEqualTo(5);
            assertThat(m.replied()).isEqualTo(4);assertThat(m.verified()).isEqualTo(2);
            assertThat(m.bookings()).isEqualTo(1);assertThat(m.unresolved()).isEqualTo(3);
            assertThat(m.medianMinutes()).isEqualTo(60.0);
            assertThat(result.usage().costInr()).isNull();
        }
    }

    private static HttpResponse<String> post(HttpClient http,int port,String path,String header,String value,Object body)throws Exception{
        var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(java.time.Duration.ofSeconds(28))
                .header("Content-Type","application/json");
        if(value!=null)request.header(header,value);
        return http.send(request.POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
    }

    private static final class Fixture implements AutoCloseable{
        final UUID tenant=UUID.randomUUID();final UUID id;final ScriptedTms fake;final HttpTms client;
        final CaseStore store;final TransactionTemplate tx;final Reschedule workflow;final OptOutSync optOut;final ReminderWork reminders;
        Fixture(String reason,String brand,String language)throws Exception{
            fake=new ScriptedTms(0);fake.add("SYN-91",1,UUID.randomUUID(),reason,brand,language);
            jdbc.update("INSERT INTO tenant(id) VALUES(?)",tenant);
            tx=new TransactionTemplate(new DataSourceTransactionManager(source));
            client=new HttpTms(fake.origin(),fake.key(),CLOCK);
            var budget=new PostgresBudget(jdbc,tx,tenant,EvidenceDigest.sha256(fake.key()));
            byte[] key=new byte[32];new java.security.SecureRandom().nextBytes(key);
            store=new CaseStore(jdbc,tenant,new ProtectedData(Base64.getEncoder().encodeToString(key)));
            var intake=new Intake(jdbc,tx,client,budget,tenant);
            assertThat(intake.step(intake.start().id()).state()).isEqualTo("COMPLETE");
            id=store.findByAwb("SYN-91");
            workflow=new Reschedule(tx,store,new SchedulingPolicy(CLOCK),client,budget);
            optOut=new OptOutSync(jdbc,tx,tenant,store,budget,client);
            reminders=new ReminderWork(jdbc,tx,tenant,store,workflow,optOut,30,60);
        }
        Reschedule.Reply turn(String text){return workflow.turn(id,UUID.randomUUID(),text);}
        public void close(){client.close();fake.close();}
    }
}
