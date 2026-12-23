package com.dellivery.reschedule;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

/** Hosted demo uses revocable database memberships; no public credential issuance endpoint. */
final class HostedDemoGrants {
    private final JdbcTemplate jdbc;
    private final UUID tenant;
    HostedDemoGrants(JdbcTemplate jdbc,UUID tenant){this.jdbc=jdbc;this.tenant=tenant;}

    boolean allowed(String authorization,boolean action){
        if(authorization==null||!authorization.matches("Bearer [A-Za-z0-9_-]{43}"))return false;
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM ops_read_session s JOIN ops_membership m
                  ON (s.tenant_id,s.principal_id)=(m.tenant_id,m.principal_id)
                  WHERE s.tenant_id=? AND s.token_hash=? AND NOT s.revoked AND s.expires_at>clock_timestamp()
                    AND m.active AND (m.role='OPS_ACTION' OR (NOT ? AND m.role='OPS_VIEW')))
                """,Boolean.class,tenant,EvidenceDigest.sha256(authorization.substring(7)),action));
    }

    void require(String authorization,boolean action){
        if(!allowed(authorization,action))throw new AccessDeniedException("Scoped operator membership required");
    }
}
