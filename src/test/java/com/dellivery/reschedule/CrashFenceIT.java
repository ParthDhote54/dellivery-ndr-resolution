package com.dellivery.reschedule;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;

class CrashFenceIT {
    private static final Clock CLOCK=Clock.fixed(Instant.parse("2026-12-22T03:00:00Z"),ZoneOffset.UTC);

    @Test void orphanedLaunchesReconcileOnlyAfterActualChildTerminationAndCooldown() throws Exception {
        assertThat(System.getenv("DELLIVERY_DB_NAME")).isEqualTo("dellivery_it");
        var source=new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:"+System.getenv("DELLIVERY_DB_PORT")+
                "/dellivery_slice_it?connectTimeout=2&socketTimeout=5","dellivery",System.getenv("DELLIVERY_DB_PASSWORD"));
        Flyway.configure().dataSource(source).cleanDisabled(true).load().migrate();
        var jdbc=new JdbcTemplate(source);var tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        var fixtures=new ArrayList<Fixture>();
        var recovery=new ArrayList<LocalProcessFence>();
        try{
            for(String mode:List.of("BEFORE_WIRE","AFTER_WIRE","FINALIZE")){
                var fixture=new Fixture(mode,jdbc,tx);fixtures.add(fixture);
                fixture.start();
            }
            for(var fixture:fixtures){
                assertThat(fixture.child.waitFor(40,TimeUnit.SECONDS)).isTrue();
                int expected=switch(fixture.mode){case "BEFORE_WIRE"->71;case "AFTER_WIRE"->72;default->73;};
                assertThat(fixture.child.exitValue()).isEqualTo(expected);
                assertThat(fixture.fake.posts.get()).isEqualTo(fixture.mode.equals("BEFORE_WIRE")?0:1);
                assertThat(jdbc.queryForObject("SELECT in_flight IS NOT NULL FROM tms_budget WHERE key_fingerprint=?",Boolean.class,fixture.fingerprint)).isTrue();
                var fence=new LocalProcessFence(fixture.fingerprint,Path.of(".runtime","crash-locks"));recovery.add(fence);
                fixture.budget=new PostgresBudget(jdbc,tx,fixture.tenant,fixture.fingerprint,fence);
                fixture.budget.recoverAbandonedLaunch();
                assertThat(jdbc.queryForObject("SELECT count(*) FROM budget_recovery WHERE key_fingerprint=?",Integer.class,fixture.fingerprint)).isEqualTo(1);
                assertThat(fixture.budget.state()).isEqualTo("COOLDOWN");
                assertThat(fixture.store.latest(fixture.id).state()).isEqualTo("HELD");
                if(fixture.mode.equals("FINALIZE"))fixture.oldReadToken=jdbc.queryForObject(
                        "SELECT read_token FROM shipment_action WHERE tenant_id=?",UUID.class,fixture.tenant);
            }
            // The budget intentionally waits a full rolling minute following a possible abandoned launch.
            Thread.sleep(61_000);
            for(var fixture:fixtures){
                var workflow=new Reschedule(tx,fixture.store,new SchedulingPolicy(CLOCK),fixture.http,fixture.budget);
                String result=workflow.reconcile(fixture.id).status();
                assertThat(result).isEqualTo(fixture.mode.equals("BEFORE_WIRE")?"HELD":"VERIFIED");
                assertThat(fixture.fake.posts.get()).isEqualTo(fixture.mode.equals("BEFORE_WIRE")?0:1);
                assertThat(fixture.fake.independentHistory("SYN-1")).hasSize(fixture.mode.equals("BEFORE_WIRE")?0:1);
                assertThat(workflow.turn(fixture.id,UUID.randomUUID(),"confirm 1 2026-12-23 evening").status()).isEqualTo(result);
                if(fixture.oldReadToken!=null)assertThat(fixture.store.finishRead(fixture.store.latest(fixture.id),fixture.oldReadToken,
                        "HELD","STALE_READ",null,null)).isFalse();
            }
        }finally{
            for(var fixture:fixtures)fixture.close();
            for(var fence:recovery)fence.close();
        }
    }

    private static final class Fixture implements AutoCloseable {
        final String mode;final UUID tenant=UUID.randomUUID();final UUID id;final ScriptedTms fake;final HttpTms http;
        final CaseStore store;final String fingerprint;PostgresBudget budget;Process child;UUID oldReadToken;
        Fixture(String mode,JdbcTemplate jdbc,TransactionTemplate tx)throws Exception{
            this.mode=mode;fake=new ScriptedTms(1);http=new HttpTms(fake.origin(),fake.key(),CLOCK);
            fingerprint=EvidenceDigest.sha256(fake.key());jdbc.update("INSERT INTO tenant(id) VALUES(?)",tenant);
            store=new CaseStore(jdbc,tenant);budget=new PostgresBudget(jdbc,tx,tenant,fingerprint);
            var intake=new Intake(jdbc,tx,http,budget,tenant);intake.step(intake.start().id());
            id=store.findByAwb("SYN-1");
            var workflow=new Reschedule(tx,store,new SchedulingPolicy(CLOCK),http,budget);
            assertThat(workflow.turn(id,UUID.randomUUID(),"2026-12-23 evening").status()).isEqualTo("RECAP");
        }
        void start() throws Exception {
            String java=Path.of(System.getProperty("java.home"),"bin","java").toString();
            String classpath=System.getProperty("surefire.test.class.path",System.getProperty("java.class.path"));
            var builder=new ProcessBuilder(java,"-cp",classpath,CrashWorkerMain.class.getName(),mode);
            var env=builder.environment();env.put("DLV_CRASH_TENANT",tenant.toString());env.put("DLV_CRASH_CASE",id.toString());
            env.put("DLV_CRASH_KEY",fake.key());env.put("DLV_CRASH_ORIGIN",fake.origin().toString());
            child=builder.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        }
        public void close(){if(child!=null&&child.isAlive())child.destroyForcibly();http.close();fake.close();}
    }
}
