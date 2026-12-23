package com.dellivery.reschedule;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;

/** Explicitly selected real read-only test. Its name is excluded from default test discovery. */
class SandboxReadProbe {
    @Test void readPreviouslyProvisionedDedicatedSandboxWithoutShipmentMutations() {
        assertThat(System.getenv("DELLIVERY_SANDBOX_READ_ENABLED")).isEqualTo("true");
        String key=System.getenv("DELLIVERY_ISOLATED_SANDBOX_KEY");
        assertThat(key!=null&&!key.isBlank()).isTrue();
        assertThat(System.getenv("DELLIVERY_DB_NAME")).isEqualTo("dellivery_it");
        var source=new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:"+System.getenv("DELLIVERY_DB_PORT")+
                "/dellivery_live_read_it?connectTimeout=2&socketTimeout=5","dellivery",System.getenv("DELLIVERY_DB_PASSWORD"));
        Flyway.configure().dataSource(source).cleanDisabled(true).load().migrate();
        var jdbc=new JdbcTemplate(source);var tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        UUID localTenant=UUID.randomUUID();jdbc.update("INSERT INTO tenant(id) VALUES(?)",localTenant);
        String fingerprint=EvidenceDigest.sha256(key);
        var budget=new PostgresBudget(jdbc,tx,localTenant,fingerprint);
        try(var sandbox=new OfficialSandboxReads(key)){
            var feed=budget.readFeed(sandbox::firstSmallPage);
            assertThat(feed.seeds()).hasSize(2);
            System.out.printf("Isolated Java feed: %d rows, total %d, next page %s%n",feed.seeds().size(),feed.total(),feed.nextPage());
            var shipment=budget.read(()->sandbox.shipment(feed.seeds().getFirst()));
            System.out.printf("Isolated Java shipment: status %s, timeline count %d, request correlation field present %s%n",
                    shipment.status(),shipment.timelineCount(),shipment.hasRequestCorrelation());
            int tested=0,positive=0;
            for(var pin:feed.seeds().stream().map(OfficialSandboxReads.Seed::pin).filter(java.util.Objects::nonNull).distinct().toList()){
                var result=budget.read(()->sandbox.pin(pin));tested++;
                if(result.valid()&&result.serviceable())positive++;
                System.out.printf("Seed postal-code probe %d: format valid=%s, serviceable=%s%n",tested,result.valid(),result.serviceable());
                if(positive>0)break;
            }
            long starts=jdbc.queryForObject("SELECT total_starts FROM tms_budget WHERE key_fingerprint=?",Long.class,fingerprint);
            System.out.printf("Isolated Java probe: %d PIN lookups, %d positive; %d durable starts; no mutations%n",tested,positive,starts);
        }
    }
}
