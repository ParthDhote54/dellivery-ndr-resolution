package com.dellivery.reschedule;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Objects;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

final class Intake {
    record Scan(UUID id, String state, int nextPage, Integer expectedTotal, int seen, OffsetDateTime updatedAt) {}
    private record Shipment(UUID id, UUID contact) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final TmsPort tms;
    private final PostgresBudget budget;
    private final UUID tenant;
    private final ProtectedData protectedData;

    Intake(JdbcTemplate jdbc, TransactionTemplate tx, TmsPort tms, PostgresBudget budget, UUID tenant) {
        this(jdbc,tx,tms,budget,tenant,new ProtectedData(""));
    }

    Intake(JdbcTemplate jdbc, TransactionTemplate tx, TmsPort tms, PostgresBudget budget, UUID tenant,ProtectedData protectedData) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.tms = tms;
        this.budget = budget;
        this.tenant = tenant;
        this.protectedData=protectedData;
    }

    Scan start() {
        return tx.execute(status -> {
            BrandPolicies.ensure(jdbc, tenant);
            UUID id = UUID.randomUUID();
            int created = jdbc.update("INSERT INTO intake_scan(tenant_id,id,state) VALUES (?,?,'RUNNING') ON CONFLICT DO NOTHING",
                    tenant, id);
            UUID current = created == 1 ? id : jdbc.queryForObject(
                    "SELECT id FROM intake_scan WHERE tenant_id=? AND state='RUNNING'", UUID.class, tenant);
            return find(current, false);
        });
    }

    Scan step(UUID id) {
        Scan requested = find(id, false);
        if (!requested.state().equals("RUNNING")) {
            return requested;
        }
        var page = budget.readFeed(() -> tms.page(requested.nextPage(), null));
        return tx.execute(status -> {
            Scan current = find(id, true);
            if (!current.state().equals("RUNNING") || current.nextPage() != requested.nextPage()) {
                return current;
            }
            if (!valid(current, page)) {
                return drift(id);
            }
            Object pageSavepoint = status.createSavepoint();
            for (var event : page.data()) {
                UUID caseId = retain(event);
                if (caseId == null || jdbc.update("""
                        INSERT INTO scan_member VALUES (?,?,?) ON CONFLICT DO NOTHING
                        """, tenant, id, caseId) != 1) {
                    status.rollbackToSavepoint(pageSavepoint);
                    return drift(id);
                }
            }
            status.releaseSavepoint(pageSavepoint);
            int seen = current.seen() + page.data().size();
            jdbc.update("""
                    UPDATE intake_scan SET next_page=?, expected_total=?, seen=?, state=?, updated_at=clock_timestamp()
                    WHERE tenant_id=? AND id=?
                    """, current.nextPage() + 1, page.total(), seen,
                    page.next_page() == null ? "COMPLETE" : "RUNNING", tenant, id);
            return find(id, false);
        });
    }

    private Scan drift(UUID id) {
        jdbc.update("UPDATE intake_scan SET state='DRIFT', updated_at=clock_timestamp() WHERE tenant_id=? AND id=?", tenant, id);
        return find(id, false);
    }

    UUID target(String awb) {
        var page=budget.read(()->tms.page(1,awb));
        if(page.data()==null||page.data().isEmpty()||page.data().size()>50||page.next_page()!=null
                ||page.total()!=page.data().size()||!valid(new Scan(UUID.randomUUID(),"RUNNING",1,null,0,null),page)) {
            throw new Reschedule.Missing();
        }
        var snapshot=budget.read(()->tms.shipment(awb));
        if(snapshot==null||!awb.equals(snapshot.awb())||!"OPEN".equals(snapshot.status())) throw new Reschedule.Missing();
        var matches=page.data().stream().filter(n->awb.equals(n.awb())&&n.attempt()==snapshot.attempt()).toList();
        if(matches.size()!=1) throw new Reschedule.Missing();
        return tx.execute(status->{
            BrandPolicies.ensure(jdbc,tenant);
            UUID id=retain(matches.getFirst());
            if(id==null) throw new Reschedule.Conflict();
            jdbc.update("UPDATE ndr_case SET target_verified=true WHERE tenant_id=? AND id=?",tenant,id);
            return id;
        });
    }

    private UUID retain(TmsPort.Ndr ndr) {
        if (ndr.contact() != null) {
            jdbc.update("INSERT INTO contact_guard(tenant_id,id) VALUES (?,?) ON CONFLICT DO NOTHING", tenant, ndr.contact());
        }
        jdbc.update("""
                INSERT INTO shipment(tenant_id,id,synthetic_awb,contact_id) VALUES (?,?,?,?) ON CONFLICT DO NOTHING
                """, tenant, UUID.randomUUID(), ndr.awb(), ndr.contact());
        Shipment shipment = jdbc.queryForObject("SELECT id, contact_id FROM shipment WHERE tenant_id=? AND synthetic_awb=?",
                (row, n) -> new Shipment(row.getObject(1, UUID.class), row.getObject(2, UUID.class)), tenant, ndr.awb());
        if (!Objects.equals(shipment.contact(), ndr.contact())) {
            return null;
        }
        jdbc.update("""
                INSERT INTO opt_out_obligation(tenant_id,shipment_id,id)
                SELECT s.tenant_id,s.id,gen_random_uuid() FROM shipment s
                JOIN contact_guard g ON (g.tenant_id,g.id)=(s.tenant_id,s.contact_id)
                WHERE s.tenant_id=? AND s.id=? AND g.suppressed ON CONFLICT DO NOTHING
                """,tenant,shipment.id());
        UUID id = UUID.randomUUID();
        String brand = ndr.brand() == null ? "STANDARD" : ndr.brand();
        String language = ndr.language() == null ? "UNKNOWN" : ndr.language();
        String city=ndr.sourceCity()==null||!protectedData.available()?null:ndr.sourceCity().strip();
        String cityDigest=city==null?null:protectedData.digest(city);
        String cityCipher=city==null?null:protectedData.encrypt(city,tenant+":"+id+":source-city");
        int created = jdbc.update("""
                INSERT INTO ndr_case(tenant_id,id,shipment_id,source_id,failed_attempt,reason,observed_at,brand,language,source_city_ciphertext,source_city_digest)
                VALUES (?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING
                """, tenant, id, shipment.id(), ndr.id(), ndr.attempt(), ndr.reason(),
                ndr.observedAt().atOffset(ZoneOffset.UTC), brand, language,cityCipher,cityDigest);
        if (created == 1) {
            jdbc.update("""
                    INSERT INTO case_timeline(tenant_id,case_id,event,revision) VALUES (?,?,'INTAKE',0)
                    """, tenant, id);
            return id;
        }
        return jdbc.query("""
                SELECT id FROM ndr_case WHERE tenant_id=? AND source_id=? AND shipment_id=? AND failed_attempt=?
                  AND reason=? AND observed_at=? AND brand=? AND (source_city_digest IS NULL OR CAST(? AS text) IS NULL OR source_city_digest=?)
                """, (row, n) -> row.getObject(1, UUID.class), tenant, ndr.id(), shipment.id(), ndr.attempt(),
                ndr.reason(), ndr.observedAt().atOffset(ZoneOffset.UTC), brand,cityDigest,cityDigest).stream().findFirst().orElse(null);
    }

    private Scan find(UUID id, boolean lock) {
        return jdbc.query("""
                SELECT id,state,next_page,expected_total,seen,updated_at FROM intake_scan WHERE tenant_id=? AND id=?
                """ + (lock ? " FOR UPDATE" : ""), (row, n) -> new Scan(row.getObject(1, UUID.class),
                row.getString(2), row.getInt(3), row.getObject(4, Integer.class), row.getInt(5),
                row.getObject(6, OffsetDateTime.class)), tenant, id).stream().findFirst()
                .orElseThrow(Reschedule.Missing::new);
    }

    private static boolean valid(Scan scan, TmsPort.Page page) {
        if (page.data() == null || page.data().size() > 50 || page.total() < 0 || page.total() > 10_000
                || scan.expectedTotal() != null && scan.expectedTotal() != page.total()) {
            return false;
        }
        int seen = scan.seen() + page.data().size();
        if (page.next_page() == null ? seen != page.total()
                : page.next_page() != scan.nextPage() + 1 || page.data().size() != 50 || seen >= page.total()) {
            return false;
        }
        var ids = new HashSet<UUID>();
        return page.data().stream().allMatch(ndr -> ndr != null && ndr.id() != null && ids.add(ndr.id())
                && ndr.awb() != null && ndr.awb().matches("SYN-[0-9]{1,20}") && ndr.attempt() > 0
                && ndr.reason() != null && ndr.reason().matches("[A-Z_]{1,40}") && ndr.observedAt() != null
                && ndr.observedAt().getNano() % 1000 == 0
                && (ndr.brand()==null || java.util.Set.of("STANDARD","RESTRICTED").contains(ndr.brand()))
                && (ndr.language()==null || java.util.Set.of("EN","HI","HINGLISH","TA","UNKNOWN").contains(ndr.language()))
                && (ndr.sourceCity()==null||!ndr.sourceCity().isBlank()&&ndr.sourceCity().length()<=60
                    &&ndr.sourceCity().codePoints().noneMatch(Character::isISOControl)));
    }
}
