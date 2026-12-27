package com.dellivery.reschedule;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

final class ParticipantSessions {
    static final int LIFETIME_SECONDS=30*60;
    private final JdbcTemplate jdbc;
    private final UUID tenant;
    private final SecureRandom random=new SecureRandom();
    ParticipantSessions(JdbcTemplate jdbc,UUID tenant){this.jdbc=jdbc;this.tenant=tenant;}

    String issue(UUID caseId,String purpose) {
        byte[] bytes=new byte[32];random.nextBytes(bytes);
        String token=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.update("""
                INSERT INTO participant_session(token_hash,tenant_id,case_id,purpose,expires_at)
                VALUES(?,?,?,?,clock_timestamp()+make_interval(secs=>?))
                """,EvidenceDigest.sha256(token),tenant,caseId,purpose,LIFETIME_SECONDS);
        return token;
    }
    UUID resolve(String token,String purpose) {
        if(token==null||!token.matches("[a-zA-Z0-9_-]{43}")) throw new Reschedule.Missing();
        return jdbc.query("""
                SELECT case_id FROM participant_session WHERE token_hash=? AND tenant_id=? AND purpose=?
                   AND expires_at>clock_timestamp() AND NOT revoked
                """,(r,n)->r.getObject(1,UUID.class),EvidenceDigest.sha256(token),tenant,purpose)
                .stream().findFirst().orElseThrow(Reschedule.Missing::new);
    }
    void revoke(String token,String purpose) {
        resolve(token,purpose);
        jdbc.update("UPDATE participant_session SET revoked=true WHERE token_hash=? AND tenant_id=? AND purpose=?",
                EvidenceDigest.sha256(token),tenant,purpose);
    }
}
