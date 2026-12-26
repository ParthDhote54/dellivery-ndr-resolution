package com.dellivery.reschedule;

import com.dellivery.DelliveryApplication;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.ConfigurableWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ControlledRescheduleIT {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-22T04:00:00Z"), ZoneOffset.UTC);
    private static final String TARGET = "SYN-1";
    private static final String DATE = "2026-12-23";
    private static DriverManagerDataSource source;
    private static JdbcTemplate jdbc;

    @BeforeAll
    static void migrateDedicatedDatabase() {
        assertThat(System.getenv("DELLIVERY_DB_NAME")).isEqualTo("dellivery_it");
        int port = Integer.parseInt(System.getenv("DELLIVERY_DB_PORT"));
        assertThat(port).isBetween(1, 65535);
        source = new DriverManagerDataSource(
                "jdbc:postgresql://127.0.0.1:%d/dellivery_slice_it?connectTimeout=2&socketTimeout=5".formatted(port),
                "dellivery", System.getenv("DELLIVERY_DB_PASSWORD"));
        Flyway.configure().dataSource(source).cleanDisabled(true).load().migrate();
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(3);
    }

    @Test
    void fortyPagesReplayAndInterruptedCursor() throws Exception {
        try (var fixture = new Fixture(2000)) {
            var scan = fixture.intake.start();
            for (int page = 1; page <= 40; page++) {
                if (page == 17) {
                    fixture.fake.failedReads.set(2);
                    var interrupted = scan;
                    assertThatThrownBy(() -> stepAfterBudgetDeferral(fixture, interrupted)).isInstanceOf(TmsPort.Failure.class);
                    assertThat(fixture.intake.start().nextPage()).isEqualTo(17);
                    assertThat(countCases(fixture)).isEqualTo(800);
                }
                scan = stepAfterBudgetDeferral(fixture, scan);
            }
            assertThat(scan.state()).isEqualTo("COMPLETE");
            assertThat(scan.seen()).isEqualTo(2000);
            assertThat(countCases(fixture)).isEqualTo(2000);
            assertThat(fixture.fake.reads.get()).isEqualTo(42);
            var replay = fixture.intake.start();
            for (int page = 1; page <= 40; page++) replay = stepAfterBudgetDeferral(fixture, replay);
            assertThat(replay.state()).isEqualTo("COMPLETE");
            assertThat(replay.seen()).isEqualTo(2000);
            assertThat(countCases(fixture)).isEqualTo(2000);
            assertThat(fixture.fake.reads.get()).isEqualTo(82);
            assertThat(fixture.fake.posts.get()).isZero();
            for (int i = 24; i < fixture.fake.wireStarts.size(); i++) {
                assertThat(fixture.fake.wireStarts.get(i) - fixture.fake.wireStarts.get(i - 24))
                        .as("time between first and twenty-fifth starts in each run of wire starts")
                        .isGreaterThanOrEqualTo(TimeUnit.SECONDS.toNanos(60));
            }
        }
    }

    private static Intake.Scan stepAfterBudgetDeferral(Fixture fixture,Intake.Scan scan) throws InterruptedException {
        int wireReads=fixture.fake.reads.get();
        // A healthy rolling limiter can defer the next request through a full quota window.
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(70);
        while(true){
            try{return fixture.intake.step(scan.id());}
            catch(PostgresBudget.Busy deferred){
                assertThat(fixture.fake.reads.get()).isEqualTo(wireReads);
                var pending=fixture.intake.start();
                assertThat(pending.id()).isEqualTo(scan.id());
                assertThat(pending.nextPage()).isEqualTo(scan.nextPage());
                assertThat(pending.seen()).isEqualTo(scan.seen());
                if(System.nanoTime()>=deadline)throw deferred;
                Thread.sleep(250);
            }
        }
    }

    @Test
    void repeatedPageDriftsAndLaterAttemptKeepsSameShipment() throws Exception {
        try (var fixture = new Fixture(51)) {
            var scan = fixture.intake.step(fixture.intake.start().id());
            fixture.fake.repeatPage = true;
            assertThat(fixture.intake.step(scan.id()).state()).isEqualTo("DRIFT");
            assertThat(countCases(fixture)).isEqualTo(50);
            fixture.fake.repeatPage = false;
            fixture.fake.add(TARGET, 2, new UUID(0, 1));
            assertThat(fixture.scanAll().seen()).isEqualTo(52);
            assertThat(countCases(fixture)).isEqualTo(52);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM shipment WHERE tenant_id=?", Integer.class,
                    fixture.tenant)).isEqualTo(51);
        }
    }

    @Test
    void protectedHttpCorrectionAndVerifiedEffectBeforeSuccess() throws Exception {
        try (var fake = new ScriptedTms(1); var http = HttpClient.newHttpClient()) {
            UUID tenant = UUID.randomUUID();
            String grant = UUID.randomUUID().toString();
            try (var app = (ConfigurableWebServerApplicationContext) new SpringApplicationBuilder(DelliveryApplication.class)
                    .profiles("local").run("--server.port=0", "--dellivery.database.name=dellivery_slice_it",
                            "--dellivery.controlled.enabled=true", "--dellivery.controlled.tenant=" + tenant,
                            "--dellivery.controlled.origin=" + fake.origin(), "--dellivery.controlled.tms-key=" + fake.key(),
                            "--dellivery.controlled.command-grant=" + grant)) {
                int port = app.getWebServer().getPort();
                var json = JsonMapper.builder().build();
                assertThat(request(http, port, "/local/cases", null, null).statusCode()).isEqualTo(403);
                assertThat(request(http, port, "/local/cases", "wrong-grant", null).statusCode()).isEqualTo(403);
                assertThat(request(http, port, "/api/eval/conversations", grant, "").statusCode()).isEqualTo(403);
                var start = request(http, port, "/local/scans", grant, "");
                assertThat(start.statusCode()).isEqualTo(200);
                String scan = json.readTree(start.body()).get("id").asString();
                assertThat(request(http, port, "/local/scans/" + scan + "/next", grant, "").body()).contains("COMPLETE");
                var cases = request(http, port, "/local/cases", grant, "");
                // GET is required for list access.
                assertThat(cases.statusCode()).isGreaterThanOrEqualTo(400);
                String listing = request(http, port, "/local/cases", grant, null).body();
                String id = json.readTree(listing).get(0).get("id").asString();
                String path = "/local/cases/" + id + "/turns";
                LocalDate tomorrow = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(1);
                LocalDate day = tomorrow.getDayOfWeek() == java.time.DayOfWeek.SUNDAY ? tomorrow.plusDays(1) : tomorrow;
                assertThat(request(http, port, path, grant, turn(day + " morning")).body()).contains("Confirm 1");
                assertThat(request(http, port, path, grant, turn("evening")).body()).contains("Confirm 2");
                assertThat(request(http, port, path, grant, turn("confirm 1 " + day + " morning")).body()).contains("CLARIFY");
                assertThat(request(http, port, path, grant, turn("yes")).body()).contains("CLARIFY");
                assertThat(fake.posts.get()).isZero();
                String exact = turn("confirm 2 " + day + " evening");
                assertThat(request(http, port, path, grant, exact).body()).contains("VERIFIED");
                var history = fake.independentHistory(TARGET);
                assertThat(history).singleElement().satisfies(effect -> {
                    assertThat(effect.date()).isEqualTo(day);
                    assertThat(effect.slot()).isEqualTo("evening");
                });
                String body = fake.independentBody(history.getFirst().request());
                assertThat(jdbc.queryForObject("""
                        SELECT count(*) FROM shipment_action WHERE tenant_id=? AND id=? AND state='VERIFIED'
                          AND canonical_body=? AND body_sha256=? AND verified_at IS NOT NULL
                        """, Integer.class, tenant, history.getFirst().request(), body, EvidenceDigest.sha256(body)))
                        .isEqualTo(1);
                assertThat(request(http, port, path, grant, exact).body()).contains("VERIFIED");
                var masked = request(http, port, "/local/cases/" + id, grant, null).body();
                assertThat(masked).contains("ATTRIBUTABLE_EFFECT")
                        .doesNotContain(TARGET, grant, fake.key(), history.getFirst().request().toString());
                assertThat(fake.posts.get()).isEqualTo(1);
            }
        }
    }

    @Test
    void lostAcknowledgementReconcilesAfterWorkerReconstructionWithoutAnotherPost() throws Exception {
        try (var fixture = new Fixture(1)) {
            fixture.scanAll();
            UUID id = fixture.caseId();
            fixture.fake.fault = ScriptedTms.WriteFault.COMMIT_AND_DROP;
            fixture.choose(id);
            assertThat(fixture.confirm(id).status()).isEqualTo("HELD");
            assertThat(fixture.fake.independentHistory(TARGET)).hasSize(1);
            assertThat(fixture.workflow().reconcile(id).status()).isEqualTo("VERIFIED");
            assertThat(fixture.fake.posts.get()).isEqualTo(1);
        }
    }

    @Test
    void noCommitAndMissingHistoryStayHeldAndNeverReplay() throws Exception {
        for (var fault : new ScriptedTms.WriteFault[]{ScriptedTms.WriteFault.DROP_BEFORE_COMMIT,
                ScriptedTms.WriteFault.COMMIT_HIDE_HISTORY}) {
            try (var fixture = new Fixture(1)) {
                fixture.scanAll();
                UUID id = fixture.caseId();
                fixture.fake.fault = fault;
                fixture.choose(id);
                assertThat(fixture.confirm(id).status()).isEqualTo("HELD");
                assertThat(fixture.workflow().reconcile(id).status()).isEqualTo("HELD");
                assertThat(fixture.fake.posts.get()).isEqualTo(1);
                assertThat(fixture.fake.independentHistory(TARGET))
                        .hasSize(fault == ScriptedTms.WriteFault.DROP_BEFORE_COMMIT ? 0 : 1);
                if (fault == ScriptedTms.WriteFault.COMMIT_HIDE_HISTORY) {
                    fixture.fake.hideHistory = false;
                    assertThat(fixture.workflow().reconcile(id).status()).isEqualTo("VERIFIED");
                    assertThat(fixture.fake.posts.get()).isEqualTo(1);
                }
            }
        }
    }

    @Test
    void duplicateAndStopAfterReservationHaveOnePossibleEffectAndNoReply() throws Exception {
        try (var fixture = new Fixture(1); var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            fixture.fake.add(TARGET, 2, new UUID(0, 1));
            fixture.scanAll();
            UUID id = fixture.caseId();
            UUID sibling = jdbc.queryForObject("SELECT id FROM ndr_case WHERE tenant_id=? AND failed_attempt=2",
                    UUID.class, fixture.tenant);
            fixture.choose(id);
            fixture.choose(sibling);
            var onWire = new CountDownLatch(1);
            var complete = new CountDownLatch(1);
            fixture.fake.atPost = () -> awaitLatch(onWire, complete);
            var sending = workers.submit(() -> fixture.confirm(id));
            try {
                assertThat(onWire.await(12, TimeUnit.SECONDS)).isTrue();
                assertThat(fixture.confirm(id).status()).isEqualTo("SENDING");
                assertThat(fixture.confirm(sibling).status()).isEqualTo("HELD");
                assertThat(fixture.workflow().turn(sibling, UUID.randomUUID(), "STOP")).isNull();
            } finally {
                complete.countDown();
            }
            assertThat(sending.get(15, TimeUnit.SECONDS)).isNull();
            assertThat(fixture.workflow().view(id).reply()).isNull();
            assertThat(fixture.workflow().view(id).contactState()).isEqualTo("SUPPRESSED");
            assertThat(fixture.workflow().view(id).optOutSync()).isEqualTo("PENDING");
            assertThat(fixture.workflow().view(id).actionState()).isEqualTo("VERIFIED");
            assertThat(fixture.fake.posts.get()).isEqualTo(1);
            assertThat(fixture.fake.independentHistory(TARGET)).hasSize(1);
        }
    }

    @Test
    void expiredReadClaimAfterStopRequiresFreshIndependentVerification() throws Exception {
        try (var fixture = new Fixture(1)) {
            fixture.scanAll();
            UUID id = fixture.caseId();
            fixture.fake.fault = ScriptedTms.WriteFault.COMMIT_AND_DROP;
            fixture.choose(id);
            assertThat(fixture.confirm(id).status()).isEqualTo("HELD");
            assertThat(fixture.workflow().turn(id, UUID.randomUUID(), "STOP")).isNull();

            var store = new CaseStore(jdbc, fixture.tenant);
            UUID expiredToken = UUID.randomUUID();
            var action = fixture.tx().execute(status -> {
                store.lock(id);
                var locked = store.lockAction(id, store.latest(id).id());
                assertThat(store.claimRead(locked, expiredToken)).isTrue();
                assertThat(store.claimRead(locked, UUID.randomUUID())).isFalse();
                return locked;
            });
            var row = store.find(id);
            var after = fixture.newBudget().read(() -> fixture.client.shipment(TARGET));
            var proof = ActionEvidence.verify(row, action.id(), store.choice(row).value(),
                    action.beforeCount(), action.beforeDigest(), after);
            assertThat(proof.state()).isEqualTo("VERIFIED");
            assertThat(proof.count()).isEqualTo(1);

            // Force the database lease boundary without sleeping or altering the production lease.
            fixture.tx().executeWithoutResult(status -> {
                store.lock(id);
                var locked = store.lockAction(id, action.id());
                assertThat(jdbc.update("""
                        UPDATE shipment_action SET read_until=clock_timestamp()-interval '1 second'
                        WHERE tenant_id=? AND id=? AND read_token=?
                        """, fixture.tenant, action.id(), expiredToken)).isEqualTo(1);
                assertThat(store.finishRead(locked, expiredToken, proof.state(), proof.reason(),
                        proof.count(), proof.digest())).isFalse();
            });
            var held = fixture.workflow().view(id);
            assertThat(held.actionState()).isEqualTo("HELD");
            assertThat(held.reply()).isNull();
            assertThat(held.contactState()).isEqualTo("SUPPRESSED");
            assertThat(held.optOutSync()).isEqualTo("PENDING");

            // Reconciliation is read-only even after suppression, and acquires a fresh token.
            int readsBeforeRecovery = fixture.fake.reads.get();
            assertThat(fixture.workflow().reconcile(id)).isNull();
            assertThat(fixture.fake.reads.get()).isGreaterThan(readsBeforeRecovery);
            var verified = fixture.workflow().view(id);
            assertThat(verified.actionState()).isEqualTo("VERIFIED");
            assertThat(verified.effectCount()).isEqualTo(1);
            assertThat(verified.reply()).isNull();
            assertThat(verified.contactState()).isEqualTo("SUPPRESSED");
            assertThat(verified.optOutSync()).isEqualTo("PENDING");
            fixture.tx().executeWithoutResult(status -> {
                store.lock(id);
                var locked = store.lockAction(id, action.id());
                assertThat(store.finishRead(locked, expiredToken, proof.state(), proof.reason(),
                        proof.count(), proof.digest())).isFalse();
            });
            assertThat(fixture.fake.posts.get()).isEqualTo(1);
            assertThat(fixture.fake.independentHistory(TARGET)).hasSize(1);
        }
    }

    @Test
    void expiredPreWireDeadlineRetiresOnlyItsOwnReservation() throws Exception {
        try (var fixture = new Fixture(1);
             var fence = new LocalProcessFence(EvidenceDigest.sha256(fixture.fake.key()),
                     java.nio.file.Path.of(".runtime", "deadline-locks"))) {
            String fingerprint = EvidenceDigest.sha256(fixture.fake.key());
            var budget = new PostgresBudget(jdbc, fixture.tx(), fixture.tenant, fingerprint, fence);
            UUID token = fixture.tx().execute(status -> budget.reserve());
            assertThat(budget.state()).isEqualTo("LAUNCH_RESERVED");

            assertThatThrownBy(() -> TurnDeadline.within(java.time.Duration.ZERO,
                    () -> budget.call(UUID.randomUUID(), () -> fixture.client.page(1, null))))
                    .isInstanceOf(PostgresBudget.Busy.class);
            assertThat(budget.state()).isEqualTo("LAUNCH_RESERVED");
            assertThatThrownBy(() -> TurnDeadline.within(java.time.Duration.ZERO,
                    () -> fixture.newBudget().call(token, () -> fixture.client.page(1, null))))
                    .isInstanceOf(PostgresBudget.Busy.class);
            assertThat(budget.state()).isEqualTo("LAUNCH_RESERVED");

            assertThatThrownBy(() -> TurnDeadline.within(java.time.Duration.ZERO,
                    () -> budget.call(token, () -> fixture.client.page(1, null))))
                    .isInstanceOf(PostgresBudget.Busy.class);
            assertThat(fixture.fake.reads.get()).isZero();
            assertThat(fixture.fake.posts.get()).isZero();
            assertThat(budget.state()).isEqualTo("COOLDOWN");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM tms_start WHERE key_fingerprint=?",
                    Integer.class, fingerprint)).isEqualTo(1);

            // No restart or out-of-band clear should be required to use the key again.
            budget.read(() -> fixture.client.page(1, null));
            assertThat(fixture.fake.reads.get()).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM tms_start WHERE key_fingerprint=?",
                    Integer.class, fingerprint)).isEqualTo(2);
            assertThat(budget.state()).isEqualTo("COOLDOWN");
        }
    }

    @Test
    void deadlineAfterDurableReservationLeavesElectiveAndOptOutHeldWithoutWire() throws Exception {
        for (boolean optOut : new boolean[]{false, true}) {
            try (var fixture = new Fixture(1)) {
                fixture.scanAll();
                UUID id = fixture.caseId();
                if (optOut) assertThat(fixture.workflow().turn(id, UUID.randomUUID(), "STOP")).isNull();
                else fixture.choose(id);

                var store = new CaseStore(jdbc, fixture.tenant);
                var budget = fixture.newBudget();
                var reachedReservation = new AtomicBoolean();
                BooleanSupplier sending = () -> Boolean.TRUE.equals(jdbc.queryForObject(optOut ? """
                        SELECT EXISTS(SELECT 1 FROM opt_out_obligation WHERE tenant_id=? AND state='SENDING')
                        """ : """
                        SELECT EXISTS(SELECT 1 FROM shipment_action WHERE tenant_id=? AND state='SENDING')
                        """, Boolean.class, fixture.tenant));
                var delayed = expireAfterCommittedReservation(sending, reachedReservation);

                if (optOut) {
                    var sync = new OptOutSync(jdbc, delayed, fixture.tenant, store, budget, fixture.client);
                    assertThat(TurnDeadline.within(Duration.ofSeconds(18), () -> sync.sync(id)))
                            .isEqualTo("HELD");
                    assertThat(jdbc.queryForObject("SELECT reason FROM opt_out_obligation WHERE tenant_id=?",
                            String.class, fixture.tenant)).isEqualTo("LAUNCH_DEFERRED");
                    assertThat(fixture.workflow().view(id).contactState()).isEqualTo("SUPPRESSED");
                    assertThat(fixture.workflow().view(id).reply()).isNull();
                } else {
                    var workflow = new Reschedule(delayed, store, new SchedulingPolicy(CLOCK), fixture.client, budget);
                    assertThat(TurnDeadline.within(Duration.ofSeconds(18), () -> workflow.turn(id,
                            UUID.randomUUID(), "confirm 1 " + DATE + " evening")).status()).isEqualTo("HELD");
                    assertThat(workflow.view(id).reason()).isEqualTo("LAUNCH_DEFERRED");
                }
                assertThat(reachedReservation).isTrue();
                assertThat(fixture.fake.posts.get()).isZero();
                assertThat(fixture.fake.independentHistory(TARGET)).isEmpty();
                assertThat(budget.state()).isEqualTo("COOLDOWN");
                budget.read(() -> fixture.client.shipment(TARGET));
                assertThat(fixture.fake.posts.get()).isZero();
            }
        }
    }

    private static TransactionTemplate expireAfterCommittedReservation(BooleanSupplier sending, AtomicBoolean reached) {
        return new TransactionTemplate(new DataSourceTransactionManager(source)) {
            @Override
            public <T> T execute(TransactionCallback<T> callback) {
                T result = super.execute(callback);
                if (!reached.get() && sending.getAsBoolean() && reached.compareAndSet(false, true)) {
                    assertThat(TurnDeadline.permits(Duration.ofSeconds(5))).isTrue();
                    // Pause outside the transaction at the actual admission boundary, not for a fixed duration.
                    long limit = System.nanoTime() + Duration.ofSeconds(18).toNanos();
                    while (TurnDeadline.permits(Duration.ofSeconds(5)) && System.nanoTime() < limit) {
                        LockSupport.parkNanos(Duration.ofMillis(10).toNanos());
                    }
                    assertThat(TurnDeadline.permits(Duration.ofSeconds(5))).isFalse();
                }
                return result;
            }
        };
    }

    @Test
    void takeoverAndStopBeforeReservationBlockSend() throws Exception {
        for (boolean stop : new boolean[]{false, true}) {
            try (var fixture = new Fixture(1); var workers = Executors.newVirtualThreadPerTaskExecutor()) {
                fixture.scanAll();
                UUID id = fixture.caseId();
                fixture.choose(id);
                var preflight = new CountDownLatch(1);
                var complete = new CountDownLatch(1);
                fixture.fake.beforeShipment = () -> awaitLatch(preflight, complete);
                var attempt = workers.submit(() -> fixture.confirm(id));
                try {
                    assertThat(preflight.await(12, TimeUnit.SECONDS)).isTrue();
                    if (stop) {
                        assertThat(fixture.workflow().turn(id, UUID.randomUUID(), "STOP")).isNull();
                    } else {
                        fixture.workflow().claim(id);
                    }
                } finally {
                    complete.countDown();
                }
                var reply = attempt.get(12, TimeUnit.SECONDS);
                if (stop) {
                    assertThat(reply).isNull();
                } else {
                    assertThat(reply.status()).isEqualTo("HUMAN_OWNER");
                }
                assertThat(fixture.workflow().view(id).actionState()).isEqualTo("CANCELLED");
                assertThat(fixture.fake.posts.get()).isZero();
            }
        }
    }

    @Test
    void closedOrPreviouslyMatchingShipmentIsNotSentAndTenantCannotCrossAccess() throws Exception {
        try (var first = new Fixture(1); var second = new Fixture(1)) {
            first.scanAll();
            second.scanAll();
            UUID firstCase = first.caseId();
            UUID secondCase = second.caseId();
            assertThat(firstCase).isNotEqualTo(secondCase);
            assertThatThrownBy(() -> second.workflow().view(firstCase)).isInstanceOf(Reschedule.Missing.class);
            try (var wrongKey = new HttpTms(first.fake.origin(), second.fake.key(), CLOCK)) {
                assertThatThrownBy(() -> wrongKey.page(1, TARGET)).isInstanceOf(TmsPort.Failure.class);
            }
            first.fake.status = "CLOSED";
            second.fake.unattributedDate = LocalDate.parse(DATE);
            second.fake.unattributedSlot = "evening";
            first.choose(firstCase);
            second.choose(secondCase);
            assertThat(first.confirm(firstCase).status()).isEqualTo("REJECTED");
            assertThat(second.confirm(secondCase).status()).isEqualTo("REJECTED");
            assertThat(first.fake.posts.get()).isZero();
            assertThat(second.fake.posts.get()).isZero();
        }
    }

    @Test
    void persists429CooldownAndSharesSpacingAcrossIndependentConnections() throws Exception {
        try (var first = new Fixture(1); var other = new Fixture(1)) {
            first.fake.throttled = true;
            assertThatThrownBy(() -> first.scanAll()).isInstanceOf(TmsPort.Failure.class);
            assertThatThrownBy(() -> first.newBudget().read(() -> first.client.page(1, null)))
                    .isInstanceOf(PostgresBudget.Busy.class);
            assertThat(first.fake.reads.get()).isEqualTo(1);
            assertThat(other.scanAll().state()).isEqualTo("COMPLETE");
            other.newBudget().read(() -> other.client.page(1, TARGET));
            double seconds = jdbc.queryForObject("""
                    SELECT extract(epoch FROM max(started_at)-min(started_at))
                    FROM tms_start WHERE key_fingerprint=?
                    """, Double.class, EvidenceDigest.sha256(other.fake.key()));
            assertThat(seconds).isGreaterThanOrEqualTo(2.5);
        }
    }

    private static int countCases(Fixture fixture) {
        return jdbc.queryForObject("SELECT count(*) FROM ndr_case WHERE tenant_id=?", Integer.class, fixture.tenant);
    }

    private static void awaitLatch(CountDownLatch entered, CountDownLatch complete) {
        entered.countDown();
        try {
            if (!complete.await(4, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Test did not release scripted request");
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(error);
        }
    }

    private static String turn(String value) {
        return """
                {"commandId":"%s","text":"%s"}
                """.formatted(UUID.randomUUID(), value);
    }

    private static HttpResponse<String> request(HttpClient client, int port, String path, String grant, String body)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(java.time.Duration.ofSeconds(28));
        if (grant != null) {
            request.header("X-Dellivery-Grant", grant);
        }
        if (body == null) {
            request.GET();
        } else {
            request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static final class Fixture implements AutoCloseable {
        final UUID tenant = UUID.randomUUID();
        final ScriptedTms fake;
        final HttpTms client;
        final Intake intake;

        Fixture(int size) throws Exception {
            fake = new ScriptedTms(size);
            client = new HttpTms(fake.origin(), fake.key(), CLOCK);
            jdbc.update("INSERT INTO tenant(id) VALUES (?)", tenant);
            intake = new Intake(jdbc, tx(), client, newBudget(), tenant);
        }

        private TransactionTemplate tx() {
            return new TransactionTemplate(new DataSourceTransactionManager(source));
        }

        PostgresBudget newBudget() {
            return new PostgresBudget(jdbc, tx(), tenant, EvidenceDigest.sha256(fake.key()));
        }

        Reschedule workflow() {
            return new Reschedule(tx(), new CaseStore(jdbc, tenant), new SchedulingPolicy(CLOCK), client, newBudget());
        }

        Intake.Scan scanAll() {
            var scan = intake.start();
            while (scan.state().equals("RUNNING")) {
                scan = intake.step(scan.id());
            }
            return scan;
        }

        UUID caseId() {
            return jdbc.queryForObject("SELECT id FROM ndr_case WHERE tenant_id=? AND failed_attempt=1",
                    UUID.class, tenant);
        }

        void choose(UUID id) {
            assertThat(workflow().turn(id, UUID.randomUUID(), DATE + " evening").status()).isEqualTo("RECAP");
        }

        Reschedule.Reply confirm(UUID id) {
            return workflow().turn(id, UUID.randomUUID(), "confirm 1 " + DATE + " evening");
        }

        public void close() {
            client.close();
            fake.close();
        }
    }
}
