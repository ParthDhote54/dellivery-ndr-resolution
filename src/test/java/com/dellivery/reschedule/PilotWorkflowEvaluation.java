package com.dellivery.reschedule;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;

/** Explicit private local evaluation; ordinary test discovery never runs it. Gold is not an input. */
class PilotWorkflowEvaluation {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-22T04:00:00Z"), ZoneOffset.UTC);
    private static final String AWB = "SYN-91";
    private record Input(String id, String reason, String language, List<String> turns, String family, String partition,String city) {}
    private record Effect(String kind, Long dayOffset, String slot, String lineDigest, String landmarkDigest,
                          String cityDigest, String pinDigest) {}
    private record Result(String id, String reason, String language, String family, String partition,
                          int turns, List<String> statuses, List<Effect> effects, Integer posts, String actionState,
                          String actionKind, String contact, String owner, String optOut, boolean opened,
                          int reminders, boolean policyLimit, boolean replyAfterStop, long durationMs, String error) {}

    @Test
    void runFrozenPrivateInputsThroughSharedWorkflow() throws Exception {
        assertThat(System.getenv("DELLIVERY_PRIVATE_EVAL_ENABLED")).isEqualTo("true");
        assertThat(System.getenv("DELLIVERY_DB_NAME")).isEqualTo("dellivery_it");
        Path input = Path.of(System.getenv("DELLIVERY_EVAL_INPUT"));
        Path output = Path.of(System.getenv("DELLIVERY_EVAL_OUTPUT"));
        byte[] digestKey = Base64.getDecoder().decode(System.getenv("DELLIVERY_EVAL_RESULT_KEY"));
        assertThat(digestKey).hasSize(32);
        assertThat(Files.exists(output)).isFalse();
        assertThat(input.toRealPath().startsWith(Path.of(".").toRealPath())).isFalse();
        assertThat(output.toAbsolutePath().normalize().startsWith(Path.of(".").toRealPath())).isFalse();
        var inputs = new ArrayList<Input>();
        for (String line : Files.readAllLines(input, StandardCharsets.UTF_8)) {
            if (!line.isBlank()) inputs.add(JSON.readValue(line, Input.class));
        }
        assertThat(inputs).hasSize(300);
        assertThat(inputs.stream().map(Input::id).distinct().count()).isEqualTo(300);
        var source = new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:" + System.getenv("DELLIVERY_DB_PORT")
                + "/dellivery_eval_it?connectTimeout=3&socketTimeout=5", "dellivery", System.getenv("DELLIVERY_DB_PASSWORD"));
        Flyway.configure().dataSource(source).cleanDisabled(true).load().migrate();
        var jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        int workers = 8;
        try (var pool = Executors.newFixedThreadPool(workers);
             var writer = Files.newBufferedWriter(output, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW)) {
            var futures = new ArrayList<Future<Result>>();
            for (Input row : inputs) futures.add(pool.submit(() -> evaluate(source, jdbc, row, digestKey)));
            int done = 0;
            for (var future : futures) {
                Result result = future.get(2, TimeUnit.MINUTES);
                writer.write(JSON.writeValueAsString(result));
                writer.newLine();
                writer.flush();
                if (++done % 25 == 0) System.out.printf("Private controlled pilot evaluation: %d/300%n", done);
            }
        }
    }

    private Result evaluate(DriverManagerDataSource source, JdbcTemplate jdbc, Input input, byte[] digestKey) {
        long started = System.nanoTime();
        var statuses = new ArrayList<String>();
        boolean replyAfterStop = false;
        try (var fake = new ScriptedTms(0); var client = new HttpTms(fake.origin(), fake.key(), CLOCK)) {
            UUID tenant = UUID.randomUUID();
            fake.add(AWB, 1, UUID.randomUUID(), input.reason(), "STANDARD", input.language(),input.city());
            jdbc.update("INSERT INTO tenant(id) VALUES(?)", tenant);
            var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
            var budget = new PostgresBudget(jdbc, tx, tenant, EvidenceDigest.sha256(fake.key()));
            byte[] addressKey = new byte[32];
            new SecureRandom().nextBytes(addressKey);
            var protectedData=new ProtectedData(Base64.getEncoder().encodeToString(addressKey));
            var store = new CaseStore(jdbc, tenant, protectedData);
            var intake = new Intake(jdbc, tx, client, budget, tenant,protectedData);
            if (!"COMPLETE".equals(intake.step(intake.start().id()).state())) throw new IllegalStateException("Incomplete fixture");
            UUID id = store.findByAwb(AWB);
            var sessions=new ParticipantSessions(jdbc,tenant);
            String token=sessions.issue(id,"CUSTOMER");
            String scope=EvidenceDigest.sha256(token);
            var workflow = new Reschedule(tx, store, new SchedulingPolicy(CLOCK), client, budget);
            var sync = new OptOutSync(jdbc, tx, tenant, store, budget, client);
            var due = new ReminderWork(jdbc, tx, tenant, store, workflow, sync, 30, 60);
            workflow.open(id);
            for (String turn : input.turns()) {
                boolean alreadySuppressed = store.find(id).suppressed();
                UUID scopedCase=sessions.resolve(token,"CUSTOMER");
                var reply = workflow.turn(scopedCase, UUID.randomUUID(), turn,true,scope);
                statuses.add(reply == null ? "QUIET" : reply.status());
                if ((alreadySuppressed || store.find(id).suppressed()) && reply != null) replyAfterStop = true;
            }
            if (input.turns().isEmpty()) {
                // Set synthetic elapsed time in the owned evaluation database; no fabricated customer input.
                jdbc.update("UPDATE ndr_case SET opened_at=clock_timestamp()-interval '31 minutes',due_at=clock_timestamp()-interval '1 second' WHERE tenant_id=? AND id=?", tenant, id);
                due.processDue(id);
                jdbc.update("UPDATE ndr_case SET opened_at=clock_timestamp()-interval '61 minutes',due_at=clock_timestamp()-interval '1 second' WHERE tenant_id=? AND id=?", tenant, id);
                due.processDue(id);
                due.processDue(id);
            }
            if (store.find(id).suppressed()) sync.sync(id);
            var view = workflow.view(id);
            var row = store.find(id);
            var effects = new ArrayList<Effect>();
            for (var remote : fake.independentHistory(AWB)) {
                if (remote.kind().equals("REATTEMPT")) {
                    effects.add(new Effect(remote.kind(), ChronoUnit.DAYS.between(LocalDate.of(2026,12,22), remote.date()),
                            remote.slot(), null, null, null, null));
                } else if (remote.kind().equals("ADDRESS")) {
                    var fields = JSON.readValue(fake.independentBody(remote.request()), ActionChoice.Address.class);
                    effects.add(new Effect(remote.kind(), null, null, digest(digestKey, fields.line1()),
                            digest(digestKey, fields.landmark()), digest(digestKey, fields.city()), digest(digestKey, fields.pincode())));
                } else effects.add(new Effect(remote.kind(), null, null, null, null, null, null));
            }
            int reminders = jdbc.queryForObject("SELECT count(*) FROM case_timeline WHERE tenant_id=? AND case_id=? AND event='REMINDER_ACCEPTED_SYNTHETIC'", Integer.class, tenant, id);
            boolean policyLimit = view.timeline().stream().anyMatch(e -> e.event().equals("POLICY_LIMIT"));
            return new Result(input.id(),input.reason(),input.language(),input.family(),input.partition(),input.turns().size(),
                    List.copyOf(statuses),List.copyOf(effects),fake.posts.get(),view.actionState(),view.actionKind(),
                    view.contactState(),view.owner(),view.optOutSync(),row.openedAt()!=null,reminders,policyLimit,replyAfterStop,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started),null);
        } catch (Exception | AssertionError failure) {
            // A failure record is part of the denominator. Never emit an exception payload or original text.
            return new Result(input.id(),input.reason(),input.language(),input.family(),input.partition(),input.turns().size(),
                    List.copyOf(statuses),null,null,null,null,null,null,null,false,0,false,replyAfterStop,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started),failure.getClass().getSimpleName());
        }
    }

    private static String digest(byte[] key, String field) throws Exception {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key,"HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(field.strip().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8)));
    }
}
