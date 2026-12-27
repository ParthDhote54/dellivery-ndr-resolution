package com.dellivery.reschedule;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

/** Hosted demo uses revocable database memberships; optional passcode exchange issues expiring tokens. */
final class HostedDemoGrants {
    static final int DEMO_SESSION_SECONDS = 4 * 3600;
    private static final SecureRandom RANDOM = new SecureRandom();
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

    String issueDemoSession(String role){
        return issueDemoSession(role,false);
    }

    String issueCompetitionView(){
        return issueDemoSession("OPS_VIEW",true);
    }

    private String issueDemoSession(String role,boolean competition){
        if(!"OPS_VIEW".equals(role)&&!"OPS_ACTION".equals(role))throw new IllegalArgumentException("Unsupported role");
        byte[] raw=new byte[32];RANDOM.nextBytes(raw);
        String token=Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        UUID principal=UUID.randomUUID();
        jdbc.update("INSERT INTO ops_membership(tenant_id,principal_id,role,active) VALUES(?,?,?,true)",tenant,principal,role);
        jdbc.update("""
                INSERT INTO ops_read_session(token_hash,tenant_id,principal_id,expires_at,competition)
                VALUES(?,?,?,clock_timestamp()+make_interval(secs=>?),?)
                """,EvidenceDigest.sha256(token),tenant,principal,DEMO_SESSION_SECONDS,competition);
        return token;
    }

    void revoke(String authorization){
        if(authorization==null||!authorization.matches("Bearer [A-Za-z0-9_-]{43}"))return;
        jdbc.update("UPDATE ops_read_session SET revoked=true WHERE tenant_id=? AND token_hash=?",
                tenant,EvidenceDigest.sha256(authorization.substring(7)));
    }
}
