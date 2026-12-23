package com.dellivery.reschedule;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;

/** Explicitly selected read-only inventory of the existing authorized isolated sandbox. */
class OfficialSandboxReadInventory {
    @Test
    void inventoryExistingIsolatedScopeWithoutMutating() throws Exception {
        run(true);
    }

    @Test
    void targetedShipmentAndPinReadWithoutMutations() throws Exception {
        run(false);
    }

    private void run(boolean full) throws Exception {
        assertThat(System.getenv("DELLIVERY_SANDBOX_READ_ENABLED")).isEqualTo("true");
        assertThat(System.getenv("DELLIVERY_DB_NAME")).isEqualTo("dellivery_it");
        String key = System.getenv("DELLIVERY_ISOLATED_SANDBOX_KEY");
        assertThat(key != null && !key.isBlank()).isTrue();
        var source = new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:" + System.getenv("DELLIVERY_DB_PORT")
                + "/dellivery_live_read_it?connectTimeout=3&socketTimeout=5", "dellivery", System.getenv("DELLIVERY_DB_PASSWORD"));
        Flyway.configure().dataSource(source).cleanDisabled(true).load().migrate();
        var jdbc = new JdbcTemplate(source);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        String fingerprint = EvidenceDigest.sha256(key);
        UUID tenant = jdbc.query("SELECT tenant_id FROM tms_budget WHERE key_fingerprint=?",
                (r,n)->r.getObject(1,UUID.class), fingerprint).stream().findFirst().orElse(null);
        if (tenant == null) {
            tenant = UUID.randomUUID();
            jdbc.update("INSERT INTO tenant(id) VALUES(?)", tenant);
        }
        var starts = new ArrayList<Long>();
        try (var fence = new LocalProcessFence(fingerprint, Path.of(".runtime", "official-read-locks"));
             var sandbox = new OfficialSandboxReads(key)) {
            var budget = new PostgresBudget(jdbc, tx, tenant, fingerprint, fence);
            budget.recoverAbandonedLaunch();
            var ndrs = new HashSet<String>();
            var awbs = new HashSet<String>();
            int page = 1, pages = 0, rows = 0, duplicates = 0, firstTotal = -1, lastTotal = -1;
            boolean drift = false, complete = false;
            OfficialSandboxReads.Seed first = null;
            List<String> firstIds = List.of();
            while (pages < (full?50:1)) {
                int current = page;
                var feed = boundedRead(budget, starts, () -> sandbox.page(current, 50));
                if (pages == 0) {
                    firstTotal = feed.total();
                    first = feed.seeds().stream().findFirst().orElse(null);
                    firstIds = feed.seeds().stream().map(OfficialSandboxReads.Seed::ndrId).toList();
                }
                lastTotal = feed.total();
                if (lastTotal != firstTotal) drift = true;
                for (var seed : feed.seeds()) {
                    rows++;
                    if (!ndrs.add(seed.ndrId())) duplicates++;
                    awbs.add(seed.awb());
                }
                pages++;
                if (feed.nextPage() == null) {complete = true; break;}
                if (feed.seeds().isEmpty()) {drift = true; break;}
                page = feed.nextPage();
                if (pages % 10 == 0) System.out.printf("Official read inventory: pages=%d, distinct NDRs=%d%n",pages,ndrs.size());
            }
            var repeated = boundedRead(budget, starts, () -> sandbox.page(1,50));
            boolean stableFirst = firstIds.equals(repeated.seeds().stream().map(OfficialSandboxReads.Seed::ndrId).toList());
            System.out.printf("Official read feed: pages=%d rows=%d uniqueNdr=%d uniqueAwb=%d duplicates=%d initialTotal=%d finalTotal=%d terminal=%s countDrift=%s firstPageStable=%s%n",
                    pages,rows,ndrs.size(),awbs.size(),duplicates,firstTotal,lastTotal,complete,drift,stableFirst);
            assertThat(first != null).isTrue();
            var seed = first;
            boolean targetProved=false;
            try {
                var targeted = boundedRead(budget,starts,()->sandbox.target(seed));
                boolean exactBinding = targeted.seeds().stream().anyMatch(s->s.ndrId().equals(seed.ndrId())
                        &&s.awb().equals(seed.awb())&&s.attempt()==seed.attempt()&&s.reason().equals(seed.reason()));
                boolean allSameAwb = targeted.seeds().stream().allMatch(s->s.awb().equals(seed.awb()));
                System.out.printf("Targeted read: shape=%s total=%d rows=%d metadataComplete=%s exact identity=%s same AWB only=%s%n",targeted.shape(),targeted.total(),targeted.seeds().size(),targeted.complete(),exactBinding,allSameAwb);
                targetProved=exactBinding&&allSameAwb&&targeted.complete();
            } catch(TmsPort.Failure failure) {
                System.out.printf("Targeted read failed: %s; continuing independent read-only probes%n",failure.fault());
            }
            var shipment = boundedRead(budget,starts,()->sandbox.shipment(seed));
            System.out.printf("Official shipment status=%s timelineCount=%d fields=%s correlationField=%s%n",shipment.status(),shipment.timelineCount(),shipment.timelineFields(),shipment.hasRequestCorrelation());
            var negative = boundedRead(budget,starts,()->sandbox.pin("000000"));
            System.out.printf("Public invalid-PIN read formatValid=%s serviceable=%s%n",negative.valid(),negative.serviceable());
            if(seed.pin()!=null){var check=boundedRead(budget,starts,()->sandbox.pin(seed.pin()));
                System.out.printf("Isolated seed PIN read formatValid=%s serviceable=%s%n",check.valid(),check.serviceable());}
            int peak=0,left=0;long minGap=Long.MAX_VALUE;
            for(int i=0;i<starts.size();i++){
                while(starts.get(i)-starts.get(left)>=Duration.ofMinutes(1).toNanos())left++;
                peak=Math.max(peak,i-left+1);
                if(i>0)minGap=Math.min(minGap,starts.get(i)-starts.get(i-1));
            }
            System.out.printf("Official read client starts=%d rolling60sPeak=%d minimumGapMs=%d; mutations=0%n",starts.size(),peak,TimeUnit.NANOSECONDS.toMillis(minGap));
            assertThat(peak).isLessThanOrEqualTo(30);
            if(full)assertThat(complete&&!drift&&duplicates==0&&ndrs.size()==firstTotal&&stableFirst).isTrue();
            assertThat(targetProved).as("targeted NDR identity and completeness").isTrue();
        }
    }

    private static <T> T boundedRead(PostgresBudget budget,List<Long> starts,Supplier<T> work) {
        long until=System.nanoTime()+Duration.ofSeconds(90).toNanos();
        for(int attempt=0; ;attempt++){
            try{return budget.readFeed(()->{starts.add(System.nanoTime());return work.get();});}
            catch(PostgresBudget.Busy deferred){if(System.nanoTime()>=until||attempt>=15)throw deferred;}
            catch(TmsPort.Failure failure){if(failure.fault()!=TmsPort.Fault.THROTTLED||System.nanoTime()>=until||attempt>=15)throw failure;}
            try{Thread.sleep(1000);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new PostgresBudget.Busy();}
        }
    }
}
