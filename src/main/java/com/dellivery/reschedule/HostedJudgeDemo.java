package com.dellivery.reschedule;

import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Issues only a desk view grant or an isolated synthetic participant grant. */
@Component
@Profile({"hosted","hosted-demo-test"})
@ConditionalOnProperty(name="dellivery.hosted.demo-enabled",havingValue="true")
final class HostedJudgeDemo {
    enum Portal { OPERATIONS, CUSTOMER }
    record Customer(HostedDemoConfiguration.Runtime runtime, UUID caseId) {}
    private record IssuanceCount(int recent, int daily) {}
    static final class Capacity extends RuntimeException {}

    private final HostedDemoConfiguration.Runtime host;
    private final HostedDemoConfiguration.RuntimeFactory factory;
    private final String code;
    private final Instant expiresAt;

    HostedJudgeDemo(HostedDemoConfiguration.Runtime host, HostedDemoConfiguration.RuntimeFactory factory,
            @Value("${dellivery.hosted.judge-access-code:}") String code,
            @Value("${dellivery.hosted.judge-access-until:}") String expiresAt,
            @Value("${dellivery.hosted.demo-access-code:}") String operatorCode) {
        this.host=host;
        this.factory=factory;
        this.code=code;
        if(!code.isEmpty()&&(!code.matches("judge-[A-Za-z0-9_-]{43}")||ControlledConfiguration.matches(code,operatorCode.trim())))
            throw new IllegalArgumentException("A separate competition demo code is required");
        this.expiresAt=code.isEmpty()?Instant.EPOCH:Instant.parse(expiresAt);
    }

    boolean accepts(String provided) {
        return !code.isEmpty()&&factory.clock().instant().isBefore(expiresAt)
                &&ControlledConfiguration.matches(code,provided);
    }

    String operationsSession() {
        return host.tx().execute(status->{
            checkQuota(Portal.OPERATIONS);
            return host.grants().issueCompetitionView();
        });
    }

    String participantSession() {
        UUID tenant=UUID.randomUUID();
        host.tx().executeWithoutResult(status->{
            checkQuota(Portal.CUSTOMER);
            factory.synthetic(tenant).createJudgeFixture(host.tenant());
        });
        // Release the issuance lock before intake and outbound budget checks for this isolated case.
        var scoped=factory.forTenant(tenant);
        var scan=scoped.intake().step(scoped.intake().start().id());
        if(!"COMPLETE".equals(scan.state())||scan.seen()!=1)throw new Reschedule.Conflict();
        UUID id=scoped.cases().findByAwb("SYN-1");
        if(scoped.workflow().open(id)==null)throw new Reschedule.Conflict();
        return scoped.tx().execute(status->{
            if(!Reschedule.canAutomate(scoped.cases().lock(id)))throw new Reschedule.Conflict();
            return scoped.sessions().issue(id,"CUSTOMER");
        });
    }

    Customer customer(String token) {
        if(token==null||!token.matches("[A-Za-z0-9_-]{43}"))throw new Reschedule.Missing();
        try {
            return new Customer(host,host.sessions().resolve(token,"CUSTOMER"));
        } catch(Reschedule.Missing notInHost) {
            if(code.isEmpty())throw notInHost;
            // Only a tenant minted by this hosted demo may resolve an alternate participant.
            UUID tenant=factory.jdbc().query("""
                    SELECT s.tenant_id FROM participant_session s JOIN demo_tenant d USING (tenant_id)
                    WHERE s.token_hash=? AND d.judge_host_tenant=?
                    """,(row,n)->row.getObject(1,UUID.class),EvidenceDigest.sha256(token),host.tenant())
                    .stream().findFirst().orElseThrow(Reschedule.Missing::new);
            var scoped=factory.forTenant(tenant);
            return new Customer(scoped,scoped.sessions().resolve(token,"CUSTOMER"));
        }
    }

    private void checkQuota(Portal portal) {
        // A short transaction serializes issuance across replicas. Each portal has its own rolling allowance.
        factory.jdbc().queryForObject("SELECT tenant_id FROM demo_tenant WHERE tenant_id=? FOR NO KEY UPDATE",
                UUID.class,host.tenant());
        if(!factory.clock().instant().isBefore(expiresAt))throw new Capacity();
        String issued=portal==Portal.CUSTOMER?
                "SELECT judge_created_at AS issued FROM demo_tenant WHERE judge_host_tenant=?":
                "SELECT issued_at AS issued FROM ops_read_session WHERE tenant_id=? AND competition";
        var count=factory.jdbc().queryForObject("""
                SELECT count(*) FILTER(WHERE issued>clock_timestamp()-interval '10 minutes'), count(*)
                FROM (%s) grants WHERE issued>clock_timestamp()-interval '24 hours'
                """.formatted(issued),(row,n)->new IssuanceCount(row.getInt(1),row.getInt(2)),host.tenant());
        if(count.recent()>=12||count.daily()>=60)throw new Capacity();
    }
}
