package com.dellivery.reschedule;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

final class PostgresBudget {
    private enum Lane { FEED, INTERACTIVE }
    static final class Busy extends RuntimeException {
        Busy() { super("TMS budget deferred"); }
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final UUID tenant;
    private final String fingerprint;
    private final LocalProcessFence fence;

    PostgresBudget(JdbcTemplate jdbc, TransactionTemplate tx, UUID tenant, String fingerprint) {
        this(jdbc,tx,tenant,fingerprint,null);
    }

    PostgresBudget(JdbcTemplate jdbc,TransactionTemplate tx,UUID tenant,String fingerprint,LocalProcessFence fence) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.tenant = tenant;
        this.fingerprint = fingerprint;
        this.fence=fence;
    }

    void recoverAbandonedLaunch() {
        if(fence==null||!fence.active()) return;
        UUID orphan=tx.execute(status->{
            // Recover only a marker written by a process under the same retained OS lock directory.
            UUID previous=jdbc.query("""
                    SELECT in_flight FROM tms_budget WHERE tenant_id=? AND key_fingerprint=? AND recovery_scope=?
                    AND in_flight IS NOT NULL AND launch_owner IS NOT NULL AND launch_owner<>? FOR UPDATE
                    """,(r,n)->r.getObject(1,UUID.class),tenant,fingerprint,fence.scope,fence.owner).stream().findFirst().orElse(null);
            if(previous==null)return null;
            int audited=jdbc.update("""
                    INSERT INTO budget_recovery(key_fingerprint,previous_token,previous_owner)
                    SELECT key_fingerprint,in_flight,launch_owner FROM tms_budget
                    WHERE tenant_id=? AND key_fingerprint=? AND recovery_scope=? AND in_flight IS NOT NULL
                      AND launch_owner IS NOT NULL AND launch_owner<>? ON CONFLICT DO NOTHING
                    """,tenant,fingerprint,fence.scope,fence.owner);
            if(audited==1)jdbc.update("""
                    UPDATE tms_budget SET in_flight=NULL,launch_owner=NULL,
                        not_before=greatest(not_before,clock_timestamp()+interval '60 seconds')
                    WHERE tenant_id=? AND key_fingerprint=? AND recovery_scope=?
                    """,tenant,fingerprint,fence.scope);
            return audited==1?previous:null;
        });
        if(orphan!=null)tx.executeWithoutResult(status->{
            jdbc.update("""
                    UPDATE shipment_action SET state='HELD',reason='ORPHANED_LAUNCH'
                    WHERE tenant_id=? AND launch_token=? AND state='SENDING'
                    """,tenant,orphan);
            jdbc.update("""
                    UPDATE opt_out_obligation SET state='HELD',reason='ORPHANED_LAUNCH',updated_at=clock_timestamp()
                    WHERE tenant_id=? AND launch_token=? AND state='SENDING'
                    """,tenant,orphan);
        });
    }

    String state() {
        return jdbc.query("""
                SELECT CASE WHEN in_flight IS NOT NULL THEN 'LAUNCH_RESERVED'
                  WHEN not_before>clock_timestamp() THEN 'COOLDOWN' ELSE 'AVAILABLE' END
                FROM tms_budget WHERE tenant_id=? AND key_fingerprint=?
                """,(row,n)->row.getString(1),tenant,fingerprint).stream().findFirst().orElse("AVAILABLE");
    }

    // Call within the reservation transaction, after the shipment and action locks for writes.
    UUID reserve() {
        return reserve(Lane.INTERACTIVE);
    }

    private UUID reserve(Lane lane) {
        if(fence!=null&&!fence.active()||!TurnDeadline.permits(Duration.ofSeconds(6))) throw new Busy();
        jdbc.update("INSERT INTO tms_budget(key_fingerprint, tenant_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                fingerprint, tenant);
        var allowed = jdbc.queryForObject("""
                SELECT tenant_id = ? AND in_flight IS NULL AND not_before <= clock_timestamp()
                  AND CASE WHEN ?='FEED' THEN
                    NOT coalesce(interactive_wait_until>clock_timestamp(),false)
                    OR NOT coalesce(last_feed_at>clock_timestamp()-interval '10 seconds',false)
                  ELSE
                    NOT coalesce(feed_wait_until>clock_timestamp(),false)
                    OR coalesce(last_feed_at>clock_timestamp()-interval '10 seconds',false)
                    OR NOT coalesce(last_interactive_at>clock_timestamp()-interval '10 seconds',false)
                  END
                FROM tms_budget WHERE key_fingerprint = ? FOR UPDATE
                """, Boolean.class, tenant,lane.name(),fingerprint);
        if (!Boolean.TRUE.equals(allowed)) {
            throw new Busy();
        }
        jdbc.update("""
                DELETE FROM tms_start WHERE key_fingerprint = ? AND started_at <= clock_timestamp() - interval '60 seconds'
                """, fingerprint);
        if (jdbc.queryForObject("SELECT count(*) FROM tms_start WHERE key_fingerprint = ?", Integer.class, fingerprint) >= 24) {
            throw new Busy();
        }
        UUID token = UUID.randomUUID();
        jdbc.update("""
                UPDATE tms_budget SET in_flight=?,launch_owner=?,recovery_scope=?,reserved_at=clock_timestamp(),total_starts=total_starts+1,
                 last_feed_at=CASE WHEN ?='FEED' THEN clock_timestamp() ELSE last_feed_at END,
                 last_interactive_at=CASE WHEN ?='INTERACTIVE' THEN clock_timestamp() ELSE last_interactive_at END,
                 feed_wait_until=CASE WHEN ?='FEED' THEN NULL ELSE feed_wait_until END,
                 interactive_wait_until=CASE WHEN ?='INTERACTIVE' THEN NULL ELSE interactive_wait_until END
                WHERE key_fingerprint=?
                """,token,fence==null?null:fence.owner,fence==null?null:fence.scope,lane.name(),lane.name(),lane.name(),lane.name(),fingerprint);
        jdbc.update("INSERT INTO tms_start VALUES (?, ?, clock_timestamp())", fingerprint, token);
        return token;
    }

    <T> T read(Supplier<T> operation) {
        return read(Lane.INTERACTIVE,operation);
    }

    <T> T readFeed(Supplier<T> operation) {
        return read(Lane.FEED,operation);
    }

    private <T> T read(Lane lane,Supplier<T> operation) {
        for (int attempt = 1; ; attempt++) {
            UUID token = await(lane,() -> tx.execute(status -> reserve(lane)));
            try {
                return call(token, operation);
            } catch (TmsPort.Failure failure) {
                if (attempt == 2 || failure.fault() != TmsPort.Fault.UNAVAILABLE) {
                    throw failure;
                }
                pause(ThreadLocalRandom.current().nextLong(50, 151));
            }
        }
    }

    <T> T call(UUID token, Supplier<T> operation) {
        if(fence!=null&&!fence.active()) throw new Busy();
        Boolean current=jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM tms_budget WHERE key_fingerprint=? AND tenant_id=? AND in_flight=?
                  AND launch_owner IS NOT DISTINCT FROM ?)
                """,Boolean.class,fingerprint,tenant,token,fence==null?null:fence.owner);
        if(!Boolean.TRUE.equals(current))throw new Busy();
        Duration cooldown = Duration.ZERO;
        try {
            // An owned reservation must be retired even when the deadline expires before the wire.
            // Keep the recorded start and normal cooldown; an abandoned or foreign owner cannot clear it.
            if(fence!=null&&!fence.active()||!TurnDeadline.permits(Duration.ofSeconds(5))) throw new Busy();
            return operation.get();
        } catch (TmsPort.Failure failure) {
            cooldown = failure.cooldown();
            throw failure;
        } finally {
            // Space the next call from completion, which is conservative even if launch was delayed.
            if(fence==null||fence.active()) {
                jdbc.update("""
                        UPDATE tms_budget SET in_flight = NULL,launch_owner=NULL,
                          not_before = greatest(not_before, clock_timestamp() + interval '2500 milliseconds',
                                                clock_timestamp() + ? * interval '1 second')
                          WHERE key_fingerprint = ? AND tenant_id = ? AND in_flight = ?
                            AND launch_owner IS NOT DISTINCT FROM ?
                        """, cooldown.toSeconds(), fingerprint, tenant, token, fence==null?null:fence.owner);
            }
        }
    }

    <T> T await(Supplier<T> admission) {
        return await(Lane.INTERACTIVE,admission);
    }

    private <T> T await(Lane lane,Supplier<T> admission) {
        long deadline = System.nanoTime() + Duration.ofSeconds(4).toNanos();
        while (true) {
            try {
                return admission.get();
            } catch (Busy deferred) {
                if (System.nanoTime() >= deadline || !TurnDeadline.permits(Duration.ofSeconds(6))) {
                    throw deferred;
                }
                jdbc.update("""
                        UPDATE tms_budget SET feed_wait_until=CASE WHEN ?='FEED' THEN clock_timestamp()+interval '5 seconds' ELSE feed_wait_until END,
                           interactive_wait_until=CASE WHEN ?='INTERACTIVE' THEN clock_timestamp()+interval '5 seconds' ELSE interactive_wait_until END
                        WHERE tenant_id=? AND key_fingerprint=?
                        """,lane.name(),lane.name(),tenant,fingerprint);
                pause(ThreadLocalRandom.current().nextLong(150, 251));
            }
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new Busy();
        }
    }
}
