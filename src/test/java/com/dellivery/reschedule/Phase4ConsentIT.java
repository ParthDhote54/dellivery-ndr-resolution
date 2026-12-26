package com.dellivery.reschedule;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class Phase4ConsentIT {
    private static final Clock CLOCK=Clock.fixed(Instant.parse("2026-12-22T04:00:00Z"),ZoneOffset.UTC);
    private static DriverManagerDataSource source;
    private static JdbcTemplate jdbc;

    @BeforeAll static void migrate() {
        assertThat(System.getenv("DELLIVERY_DB_NAME")).isEqualTo("dellivery_it");
        source=new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:"+System.getenv("DELLIVERY_DB_PORT")
                +"/dellivery_slice_it?connectTimeout=2&socketTimeout=5","dellivery",System.getenv("DELLIVERY_DB_PASSWORD"));
        Flyway.configure().dataSource(source).cleanDisabled(true).load().migrate();
        jdbc=new JdbcTemplate(source);
    }

    @Test void sameDayCutoffInvalidatesConfirmationAndCorrectionRequiresFreshConsent() throws Exception {
        var time=new AtomicReference<>(Instant.parse("2026-12-22T03:29:59Z"));
        InstantSource source=time::get;
        Clock clock=source.withZone(ZoneOffset.UTC);
        var calendar=SchedulingPolicy.fromCutoffs(clock,"morning=09:00,evening=17:00");
        try(var f=new Fixture("FUTURE_DELIVERY_REQUESTED",null,"EN",false,calendar)){
            String scope=EvidenceDigest.sha256(f.token);
            assertThat(f.workflow.customerTurn(f.id,UUID.randomUUID(),"today morning",scope).status()).isEqualTo("RECAP");
            String original=f.workflow.customer(f.id,scope).confirmation();
            assertThat(original).isEqualTo("confirm 1 2026-12-22 morning");
            time.set(Instant.parse("2026-12-22T03:30:00Z"));
            assertThat(f.workflow.customer(f.id,scope).confirmation()).isNull();
            assertThat(f.workflow.customerTurn(f.id,UUID.randomUUID(),original,scope).message())
                    .contains("evening").doesNotContain("morning");
            assertThat(f.workflow.view(f.id).actionState()).isNull();
            assertThat(f.workflow.customerTurn(f.id,UUID.randomUUID(),"tomorrow evening",scope).status()).isEqualTo("RECAP");
            assertThat(f.workflow.customerTurn(f.id,UUID.randomUUID(),original,scope).status()).isNotEqualTo("VERIFIED");
            assertThat(f.workflow.view(f.id).actionState()).isNull();
            String corrected=f.workflow.customer(f.id,scope).confirmation();
            assertThat(corrected).isEqualTo("confirm 2 2026-12-23 evening");
            assertThat(f.workflow.customerTurn(f.id,UUID.randomUUID(),corrected,scope).status()).isEqualTo("VERIFIED");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM shipment_action WHERE tenant_id=? AND state='VERIFIED' AND evidence_count=1",
                    Integer.class,f.tenant)).isEqualTo(1);
        }
    }

    @Test void immediateScopedAffirmativeAndForeignReferenceStayDistinct() throws Exception {
        try(var f=new Fixture("CUSTOMER_NOT_REACHABLE",null)){
            assertThat(f.turn(f.token,"Please deliver tomorrow evening").status()).isEqualTo("RECAP");
            String other=f.sessions.issue(f.id,"CUSTOMER");
            assertThat(f.turn(other,"yes").status()).isEqualTo("CLARIFY");
            assertThat(f.turn(other,"confirm 1 2026-12-23 evening").status()).isEqualTo("CLARIFY");
            assertThat(f.fake.posts.get()).isZero();
            assertThat(f.turn(f.token,"yes tomorrow evening").status()).isEqualTo("VERIFIED");
            assertThat(f.fake.independentHistory("SYN-91")).hasSize(1);
        }
        try(var f=new Fixture("CUSTOMER_NOT_REACHABLE",null)){
            assertThat(f.turn(f.token,"நாளை மாலை வரவும்").status()).isEqualTo("RECAP");
            assertThat(f.turn(f.token,"ஆம்").status()).isEqualTo("VERIFIED");
            assertThat(f.fake.posts.get()).isEqualTo(1);
        }
    }

    @Test void correctedRecapRejectsGenericYesButExactNaturalAgreementWorks() throws Exception {
        try(var f=new Fixture("FUTURE_DELIVERY_REQUESTED",null)){
            assertThat(f.turn(f.token,"Tomorrow morning").revision()).isEqualTo(1);
            assertThat(f.turn(f.token,"evening").revision()).isEqualTo(2);
            assertThat(f.turn(f.token,"yes").status()).isEqualTo("CLARIFY");
            assertThat(f.fake.posts.get()).isZero();
            assertThat(f.turn(f.token,"yes tomorrow evening").status()).isEqualTo("VERIFIED");
            assertThat(f.fake.independentHistory("SYN-91")).singleElement().satisfies(e->assertThat(e.slot()).isEqualTo("evening"));
        }
    }

    @Test void addressCityContextAndIncompleteDraftAreProtectedAndMustBeConfirmed() throws Exception {
        try(var f=new Fixture("ADDRESS_ISSUE","Synthetic City")){
            assertThat(f.turn(f.token,"Address: House 12, Main Road, near Library, PIN 12345").status()).isEqualTo("CLARIFY");
            assertThat(f.fake.posts.get()).isZero();
            String encrypted=jdbc.queryForObject("SELECT source_city_ciphertext||address_draft_ciphertext FROM ndr_case WHERE tenant_id=? AND id=?",String.class,f.tenant,f.id);
            assertThat(encrypted).doesNotContain("Synthetic City","House 12","12345","Library");
            var recap=f.turn(f.token,"PIN 123456");
            assertThat(recap.status()).isEqualTo("RECAP");
            assertThat(recap.message()).contains("House 12, Main Road","Library","Synthetic City","123456");
            assertThat(f.fake.posts.get()).isZero();
            assertThat(f.turn(f.token,"yes").status()).isEqualTo("VERIFIED");
            assertThat(f.fake.independentHistory("SYN-91")).singleElement().satisfies(effect->{
                assertThat(effect.kind()).isEqualTo("ADDRESS");
                assertThat(f.fake.independentBody(effect.request())).contains("Synthetic City","123456");
            });
            assertThat(jdbc.queryForObject("SELECT address_draft_ciphertext IS NULL FROM ndr_case WHERE tenant_id=? AND id=?",Boolean.class,f.tenant,f.id)).isTrue();
        }
    }

    @Test void unsupportedMaterialCorrectionInvalidatesPreviousRecap() throws Exception {
        try(var f=new Fixture("FUTURE_DELIVERY_REQUESTED",null)){
            assertThat(f.turn(f.token,"tomorrow morning").revision()).isEqualTo(1);
            assertThat(f.turn(f.token,"tomorrow evening 8 pm").revision()).isEqualTo(2);
            assertThat(f.turn(f.token,"confirm 1 2026-12-23 morning").status()).isEqualTo("CLARIFY");
            assertThat(f.fake.posts.get()).isZero();
            assertThat(f.turn(f.token,"tomorrow evening").revision()).isEqualTo(3);
            assertThat(f.turn(f.token,"confirm 3 2026-12-23 evening").status()).isEqualTo("VERIFIED");
            assertThat(f.fake.independentHistory("SYN-91")).singleElement().satisfies(e->assertThat(e.slot()).isEqualTo("evening"));
        }
    }

    @Test void independentMultilingualAddressCorrectionsProduceExactVerifiedFields() throws Exception {
        record Challenge(String language,String turn,String yes) {}
        var challenges=List.of(
                new Challenge("EN","House number is missing. Full address: Flat 7, Park Street, near Library, PIN 123456","yes"),
                new Challenge("HINGLISH","Ghar number galat tha. Flat 7, Park Street, Library ke paas, pin 123456","haan"),
                new Challenge("HI","पता गलत है। Flat 7, Park Street, Library के पास, पिनकोड 123456","हाँ"),
                new Challenge("TA","முகவரி தவறு. Flat 7, Park Street, Library அருகில், பின்கோடு 123456","ஆம்"));
        var expected=new ActionChoice.Address("Flat 7, Park Street","Library","Synthetic City","123456");
        for(var challenge:challenges)try(var f=new Fixture("ADDRESS_ISSUE","Synthetic City",challenge.language(),false)){
            var recap=f.turn(f.token,challenge.turn());
            assertThat(recap.status()).isEqualTo("RECAP");
            assertThat(recap.message()).contains(expected.line1(),expected.landmark(),expected.city(),expected.pincode());
            assertThat(f.fake.posts.get()).isZero();
            assertThat(f.turn(f.token,challenge.yes()).status()).isEqualTo("VERIFIED");
            assertThat(f.fake.independentHistory("SYN-91")).singleElement().satisfies(effect->{
                assertThat(effect.kind()).isEqualTo("ADDRESS");
                var body=JsonMapper.builder().build().readValue(f.fake.independentBody(effect.request()),ActionChoice.Address.class);
                assertThat(body).isEqualTo(expected);
            });
            assertThat(f.workflow.view(f.id).toString()).doesNotContain(expected.line1(),expected.landmark(),expected.city(),expected.pincode());
            assertThat(f.fake.posts.get()).isEqualTo(1);
        }
    }

    @Test void ambiguousAddressEditRetiresPriorRecapAndNeverReusesItsConsent() throws Exception {
        try(var f=new Fixture("ADDRESS_ISSUE","Synthetic City")){
            assertThat(f.turn(f.token,"House 12, Main Road, near Library, PIN 123456").revision()).isEqualTo(1);
            assertThat(f.turn(f.token,"New address: House 99, PIN unknown").revision()).isEqualTo(2);
            assertThat(f.turn(f.token,"confirm 1 address").status()).isEqualTo("CLARIFY");
            assertThat(f.fake.posts.get()).isZero();
            assertThat(f.turn(f.token,"House 99, New Road, near School, city: New City, PIN 654321").revision()).isEqualTo(3);
            assertThat(f.turn(f.token,"yes").status()).isEqualTo("CLARIFY");
            assertThat(f.fake.posts.get()).isZero();
            assertThat(f.turn(f.token,"confirm 3 address").status()).isEqualTo("VERIFIED");
            assertThat(f.fake.independentHistory("SYN-91")).singleElement().satisfies(effect->{
                var body=JsonMapper.builder().build().readValue(f.fake.independentBody(effect.request()),ActionChoice.Address.class);
                assertThat(body).isEqualTo(new ActionChoice.Address("House 99, New Road","School","New City","654321"));
            });
        }
    }

    @Test void contextualPinRepairRequiresAnIncompleteProtectedDraftAndFreshLookup() throws Exception {
        try(var f=new Fixture("ADDRESS_ISSUE","Synthetic City","HI",false)){
            assertThat(f.turn(f.token,"पता गलत है। Flat 7, Park Street, Library के पास, पिनकोड 12345").status()).isEqualTo("CLARIFY");
            assertThat(f.fake.posts.get()).isZero();
            var recap=f.turn(f.token,"क्षमा कीजिए, ०१२३४५ है");
            assertThat(recap.status()).isEqualTo("RECAP");
            assertThat(recap.message()).contains("Flat 7, Park Street","Library","Synthetic City","012345");
            assertThat(f.fake.posts.get()).isZero();
            f.fake.serviceable=false;
            assertThat(f.turn(f.token,"हाँ").status()).isEqualTo("REJECTED");
            assertThat(f.workflow.view(f.id).reason()).isEqualTo("PIN_NOT_SERVICEABLE");
            assertThat(f.fake.posts.get()).isZero();
            f.fake.serviceable=true;
            assertThat(f.turn(f.token,"PIN is 654321").revision()).isEqualTo(2);
            assertThat(f.turn(f.token,"हाँ").status()).isEqualTo("CLARIFY");
            assertThat(f.fake.posts.get()).isZero();
            assertThat(f.turn(f.token,"confirm 2 address").status()).isEqualTo("VERIFIED");
            assertThat(f.fake.independentHistory("SYN-91")).singleElement().satisfies(effect->{
                var body=JsonMapper.builder().build().readValue(f.fake.independentBody(effect.request()),ActionChoice.Address.class);
                assertThat(body).isEqualTo(new ActionChoice.Address("Flat 7, Park Street","Library","Synthetic City","654321"));
            });
        }
    }

    @Test void multilingualStopCancelsPendingWorkAcrossContactAndSurvivesReconstruction() throws Exception {
        try(var f=new Fixture("CUSTOMER_NOT_REACHABLE",null,"HINGLISH",true);var executor=Executors.newVirtualThreadPerTaskExecutor()){
            assertThat(f.turn(f.token,"tomorrow afternoon").status()).isEqualTo("RECAP");
            UUID sibling=f.store.findByAwb("SYN-92");
            String siblingToken=f.sessions.issue(sibling,"CUSTOMER");
            var entered=new CountDownLatch(1);var proceed=new CountDownLatch(1);
            f.fake.beforeShipment=()->{
                entered.countDown();
                try {if(!proceed.await(5,TimeUnit.SECONDS))throw new IllegalStateException("test barrier");}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException("test interrupted");}
            };
            var confirmation=executor.submit(()->f.turn(f.token,"haan"));
            try {
                assertThat(entered.await(12,TimeUnit.SECONDS)).isTrue();
                assertThat(f.turn(siblingToken,"Stop bhejna band karo")).isNull();
            } finally {proceed.countDown();}
            assertThat(confirmation.get(18,TimeUnit.SECONDS)).isNull();
            assertThat(f.fake.posts.get()).isZero();
            assertThat(f.workflow.view(f.id).actionState()).isEqualTo("CANCELLED");
            var recovered=new Reschedule(f.tx,new CaseStore(jdbc,f.tenant),new SchedulingPolicy(CLOCK),f.client,f.budget);
            for(UUID id:List.of(f.id,sibling)){
                assertThat(recovered.view(id).contactState()).isEqualTo("SUPPRESSED");
                assertThat(recovered.view(id).optOutSync()).isEqualTo("PENDING");
                assertThat(recovered.turn(id,UUID.randomUUID(),"tomorrow evening")).isNull();
                recovered.claim(id);
                assertThatThrownBy(()->recovered.humanQuestion(id,UUID.randomUUID(),1,recovered.view(id).revision()))
                        .isInstanceOf(Reschedule.Conflict.class);
            }
            assertThat(f.fake.posts.get()).isZero();
            f.fake.beforeShipment=()->{};
            assertThat(f.optOut.sync(f.id)).isEqualTo("VERIFIED");
            assertThat(f.optOut.sync(f.id)).isEqualTo("VERIFIED");
            assertThat(f.fake.independentHistory("SYN-91")).singleElement().satisfies(effect->assertThat(effect.kind()).isEqualTo("OPT_OUT"));
            assertThat(f.fake.posts.get()).isEqualTo(1);
        }
    }

    @Test void revokingReferenceDuringPreflightCancelsUnsentIntent() throws Exception {
        try(var f=new Fixture("CUSTOMER_NOT_REACHABLE",null);var executor=Executors.newVirtualThreadPerTaskExecutor()){
            assertThat(f.turn(f.token,"tomorrow afternoon").status()).isEqualTo("RECAP");
            var entered=new CountDownLatch(1);var proceed=new CountDownLatch(1);
            f.fake.beforeShipment=()->{
                entered.countDown();
                try {if(!proceed.await(5,TimeUnit.SECONDS))throw new IllegalStateException("test barrier");}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException("test interrupted");}
            };
            var confirmation=executor.submit(()->f.turn(f.token,"yes"));
            try{assertThat(entered.await(12,TimeUnit.SECONDS)).isTrue();f.sessions.revoke(f.token,"CUSTOMER");}
            finally{proceed.countDown();}
            assertThat(confirmation.get(18,TimeUnit.SECONDS).status()).isEqualTo("CANCELLED");
            assertThat(f.fake.posts.get()).isZero();
            assertThat(f.workflow.view(f.id).reason()).isEqualTo("AUTHORITY_CHANGED");
        }
    }

    @Test void concurrentMaterialCorrectionCancelsUnsentConfirmationAndRemainsExplicit() throws Exception {
        try(var f=new Fixture("FUTURE_DELIVERY_REQUESTED",null);var executor=Executors.newVirtualThreadPerTaskExecutor()){
            assertThat(f.turn(f.token,"tomorrow morning").revision()).isEqualTo(1);
            var entered=new CountDownLatch(1);var proceed=new CountDownLatch(1);
            f.fake.beforeShipment=()->{
                entered.countDown();
                try{if(!proceed.await(5,TimeUnit.SECONDS))throw new IllegalStateException("test barrier");}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException("test interrupted");}
            };
            var confirmation=executor.submit(()->f.turn(f.token,"confirm 1 2026-12-23 morning"));
            try{
                assertThat(entered.await(12,TimeUnit.SECONDS)).isTrue();
                assertThat(f.turn(f.token,"tomorrow evening").revision()).isEqualTo(2);
            }finally{proceed.countDown();}
            assertThat(confirmation.get(18,TimeUnit.SECONDS).revision()).isEqualTo(2);
            assertThat(f.fake.posts.get()).isZero();
            f.fake.beforeShipment=()->{};
            assertThat(f.turn(f.token,"confirm 1 2026-12-23 morning").status()).isEqualTo("CLARIFY");
            assertThat(f.turn(f.token,"yes").status()).isEqualTo("CLARIFY");
            assertThat(f.fake.posts.get()).isZero();
            assertThat(f.turn(f.token,"confirm 2 2026-12-23 evening").status()).isEqualTo("VERIFIED");
            assertThat(f.fake.independentHistory("SYN-91")).singleElement().satisfies(effect->assertThat(effect.slot()).isEqualTo("evening"));
        }
    }

    @Test void correctionDuringPossibleDispatchCannotCreateSecondEffect() throws Exception {
        try(var f=new Fixture("FUTURE_DELIVERY_REQUESTED",null);var executor=Executors.newVirtualThreadPerTaskExecutor()){
            assertThat(f.turn(f.token,"tomorrow morning").revision()).isEqualTo(1);
            var entered=new CountDownLatch(1);var proceed=new CountDownLatch(1);
            f.fake.atPost=()->{
                entered.countDown();
                try{if(!proceed.await(5,TimeUnit.SECONDS))throw new IllegalStateException("test barrier");}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException("test interrupted");}
            };
            var confirmation=executor.submit(()->f.turn(f.token,"confirm 1 2026-12-23 morning"));
            try{
                assertThat(entered.await(12,TimeUnit.SECONDS)).isTrue();
                assertThat(f.turn(f.token,"tomorrow evening").status()).isEqualTo("SENDING");
                assertThat(f.workflow.view(f.id).revision()).isEqualTo(1);
            }finally{proceed.countDown();}
            assertThat(confirmation.get(18,TimeUnit.SECONDS).status()).isEqualTo("VERIFIED");
            assertThat(f.turn(f.token,"confirm 2 2026-12-23 evening").status()).isEqualTo("HUMAN_OWNER");
            assertThat(f.fake.posts.get()).isEqualTo(1);
            assertThat(f.fake.independentHistory("SYN-91")).singleElement().satisfies(effect->assertThat(effect.slot()).isEqualTo("morning"));
        }
    }

    @Test void stopAndDueReminderSerializeAcrossBrandsAndNoLaterAcceptance() throws Exception {
        try(var f=new Fixture("CUSTOMER_NOT_REACHABLE",null,"EN",true);var executor=Executors.newVirtualThreadPerTaskExecutor()){
            UUID sibling=f.store.findByAwb("SYN-92");
            assertThat(f.workflow.open(sibling)).isNotNull();
            jdbc.update("UPDATE ndr_case SET opened_at=clock_timestamp()-interval '31 minutes',due_at=clock_timestamp()-interval '1 second' WHERE tenant_id=? AND id=?",f.tenant,sibling);
            var reminder=new ReminderWork(jdbc,f.tx,f.tenant,f.store,f.workflow,f.optOut,30,60);
            var go=new CountDownLatch(1);
            var stop=executor.submit(()->{go.await();return f.turn(f.token,"Stop contacting me");});
            var due=executor.submit(()->{go.await();reminder.processDue(sibling);return null;});
            go.countDown();
            assertThat(stop.get(15,TimeUnit.SECONDS)).isNull();due.get(15,TimeUnit.SECONDS);
            long stopSequence=f.store.timeline(f.id).stream().filter(e->e.event().equals("STOP_LOCAL")).findFirst().orElseThrow().sequence();
            assertThat(f.store.timeline(sibling).stream().filter(e->e.event().equals("REMINDER_ACCEPTED_SYNTHETIC")))
                    .allMatch(e->e.sequence()<stopSequence);
            reminder.processDue(sibling);
            assertThat(f.workflow.view(sibling).contactState()).isEqualTo("SUPPRESSED");
            assertThat(f.store.timeline(sibling).stream().filter(e->e.event().equals("REMINDER_ACCEPTED_SYNTHETIC"))).hasSizeLessThanOrEqualTo(1);
            f.workflow.claim(sibling);
            assertThatThrownBy(()->f.workflow.humanQuestion(sibling,UUID.randomUUID(),1,f.workflow.view(sibling).revision())).isInstanceOf(Reschedule.Conflict.class);
            assertThat(f.fake.posts.get()).isZero();
        }
    }

    @Test void denialCancellationAndCashContextStillRequireConfirmedCurrentEffects() throws Exception {
        try(var f=new Fixture("CUSTOMER_REFUSED",null,"HINGLISH",false)){
            assertThat(f.turn(f.token,"Maine yeh order hi nahin kara. Return kar do.").status()).isEqualTo("RECAP");
            assertThat(f.fake.posts.get()).isZero();
            assertThat(f.turn(f.token,"Haan theek hai").status()).isEqualTo("VERIFIED");
            assertThat(f.turn(f.token,"Haan theek hai").status()).isEqualTo("VERIFIED");
            assertThat(f.fake.posts.get()).isEqualTo(1);
            assertThat(f.fake.independentHistory("SYN-91")).singleElement().satisfies(effect->assertThat(effect.kind()).isEqualTo("RTO"));
        }
        try(var f=new Fixture("COD_NOT_READY",null)){
            assertThat(f.turn(f.token,"I had no cash. Can I pay online instead?").status()).isEqualTo("RECAP");
            assertThat(f.fake.posts.get()).isZero();
            assertThat(f.turn(f.token,"yes, correct").status()).isEqualTo("VERIFIED");
            assertThat(f.fake.independentHistory("SYN-91")).singleElement().satisfies(effect->assertThat(effect.kind()).isEqualTo("PREPAID"));
        }
    }

    private static final class Fixture implements AutoCloseable {
        final UUID tenant=UUID.randomUUID(),id;
        final ScriptedTms fake;
        final HttpTms client;
        final ParticipantSessions sessions;
        final String token;
        final Reschedule workflow;
        final TransactionTemplate tx;
        final PostgresBudget budget;
        final CaseStore store;
        final OptOutSync optOut;
        Fixture(String reason,String city) throws Exception {
            this(reason,city,"EN",false);
        }
        Fixture(String reason,String city,String language,boolean sibling) throws Exception {
            this(reason,city,language,sibling,new SchedulingPolicy(CLOCK));
        }
        Fixture(String reason,String city,String language,boolean sibling,SchedulingPolicy calendar) throws Exception {
            fake=new ScriptedTms(0);UUID contact=UUID.randomUUID();
            fake.add("SYN-91",1,contact,reason,"STANDARD",language,city);
            if(sibling)fake.add("SYN-92",1,contact,reason,"RESTRICTED",language,city);
            client=new HttpTms(fake.origin(),fake.key(),CLOCK);
            jdbc.update("INSERT INTO tenant(id) VALUES(?)",tenant);
            tx=new TransactionTemplate(new DataSourceTransactionManager(source));
            budget=new PostgresBudget(jdbc,tx,tenant,EvidenceDigest.sha256(fake.key()));
            byte[] key=new byte[32];new SecureRandom().nextBytes(key);
            var protection=new ProtectedData(Base64.getEncoder().encodeToString(key));
            store=new CaseStore(jdbc,tenant,protection);
            var intake=new Intake(jdbc,tx,client,budget,tenant,protection);
            assertThat(intake.step(intake.start().id()).state()).isEqualTo("COMPLETE");
            id=store.findByAwb("SYN-91");workflow=new Reschedule(tx,store,calendar,client,budget);
            sessions=new ParticipantSessions(jdbc,tenant);token=sessions.issue(id,"CUSTOMER");
            optOut=new OptOutSync(jdbc,tx,tenant,store,budget,client);
        }
        Reschedule.Reply turn(String reference,String text){return workflow.turn(sessions.resolve(reference,"CUSTOMER"),
                UUID.randomUUID(),text,true,EvidenceDigest.sha256(reference));}
        @Override public void close(){client.close();fake.close();}
    }
}
