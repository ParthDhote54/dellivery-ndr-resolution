package com.dellivery.reschedule;

import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/** Test-only child JVM. Each crash exits the real OS process while the durable marker exists. */
final class CrashWorkerMain {
    public static void main(String[] args) {
        String mode=args[0];
        UUID tenant=UUID.fromString(System.getenv("DLV_CRASH_TENANT"));
        UUID id=UUID.fromString(System.getenv("DLV_CRASH_CASE"));
        String key=System.getenv("DLV_CRASH_KEY");
        String fingerprint=EvidenceDigest.sha256(key);
        var source=new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:"+System.getenv("DELLIVERY_DB_PORT")+
                "/dellivery_slice_it?connectTimeout=2&socketTimeout=5","dellivery",System.getenv("DELLIVERY_DB_PASSWORD"));
        var jdbc=new JdbcTemplate(source);var tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        var clock=Clock.fixed(Instant.parse("2026-12-22T03:00:00Z"),ZoneOffset.UTC);
        try(var fence=new LocalProcessFence(fingerprint,Path.of(".runtime","crash-locks"));
            var http=new HttpTms(URI.create(System.getenv("DLV_CRASH_ORIGIN")),key,clock)){
            var budget=new PostgresBudget(jdbc,tx,tenant,fingerprint,fence);
            var port=new TmsPort(){
                private boolean wrote;
                public Page page(int page,String awb){return http.page(page,awb);}
                public Serviceability serviceability(String pin){return http.serviceability(pin);}
                public Snapshot shipment(String awb){
                    var response=http.shipment(awb);
                    if(wrote&&mode.equals("FINALIZE")) Runtime.getRuntime().halt(73);
                    return response;
                }
                public void mutate(String awb,UUID action,ActionChoice.Kind kind,String body){
                    if(mode.equals("BEFORE_WIRE"))Runtime.getRuntime().halt(71);
                    http.mutate(awb,action,kind,body);wrote=true;
                    if(mode.equals("AFTER_WIRE"))Runtime.getRuntime().halt(72);
                }
            };
            var workflow=new Reschedule(tx,new CaseStore(jdbc,tenant),new SchedulingPolicy(clock),port,budget);
            workflow.turn(id,UUID.randomUUID(),"confirm 1 2026-12-23 evening");
        }
        throw new IllegalStateException("Crash boundary was not reached");
    }
}
