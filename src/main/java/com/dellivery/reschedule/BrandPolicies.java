package com.dellivery.reschedule;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

final class BrandPolicies {
    static void ensure(JdbcTemplate jdbc, UUID tenant) {
        jdbc.update("""
                INSERT INTO brand_policy VALUES (?,'STANDARD',1,'REATTEMPT,ADDRESS,PREPAID,RTO','EN,HI,HINGLISH,TA','NEUTRAL')
                ON CONFLICT DO NOTHING
                """, tenant);
        jdbc.update("""
                INSERT INTO brand_policy VALUES (?,'RESTRICTED',1,'REATTEMPT,RTO','EN,HI','FORMAL')
                ON CONFLICT DO NOTHING
                """, tenant);
    }

    record Policy(String brand,int version,String actions,String languages,String tone) {
        boolean allows(ActionChoice.Kind action, Language language) {
            return Set.of(actions.split(",")).contains(action.name()) && languageAllowed(language);
        }
        boolean languageAllowed(Language language) {
            return Set.of(languages.split(",")).contains(language.name());
        }
    }

    private final JdbcTemplate jdbc;
    private final UUID tenant;
    BrandPolicies(JdbcTemplate jdbc,UUID tenant) {this.jdbc=jdbc;this.tenant=tenant;}

    Policy current(String brand) {
        return jdbc.query("""
                SELECT brand,version,actions,languages,tone FROM brand_policy
                WHERE tenant_id=? AND brand=? ORDER BY version DESC LIMIT 1
                """, (r,n)->new Policy(r.getString(1),r.getInt(2),r.getString(3),r.getString(4),r.getString(5)),
                tenant,brand).stream().findFirst().orElse(null);
    }

    List<Policy> currentAll() {
        return jdbc.query("""
                SELECT DISTINCT ON(brand) brand,version,actions,languages,tone FROM brand_policy
                WHERE tenant_id=? ORDER BY brand,version DESC
                """,(r,n)->new Policy(r.getString(1),r.getInt(2),r.getString(3),r.getString(4),r.getString(5)),tenant);
    }

    void narrow(String brand,int expected,List<String> actions,List<String> languages,String tone) {
        // Lock the initial version to serialize updates and dispatch policy checks.
        jdbc.queryForObject("SELECT version FROM brand_policy WHERE tenant_id=? AND brand=? AND version=1 FOR UPDATE",
                Integer.class,tenant,brand);
        Policy old=current(brand);
        if(old==null || old.version()!=expected || actions==null || languages==null || actions.isEmpty() || languages.isEmpty()
                || actions.stream().anyMatch(v->v==null||!Set.of(old.actions().split(",")).contains(v))
                || languages.stream().anyMatch(v->v==null||!Set.of(old.languages().split(",")).contains(v))
                || !Set.of("NEUTRAL","FORMAL").contains(tone==null?"":tone)) {
            throw new Reschedule.Conflict();
        }
        jdbc.update("INSERT INTO brand_policy VALUES (?,?,?,?,?,?)",tenant,brand,expected+1,
                String.join(",",actions.stream().distinct().toList()),String.join(",",languages.stream().distinct().toList()),tone);
    }

    Policy lockCurrent(String brand) {
        jdbc.queryForObject("SELECT version FROM brand_policy WHERE tenant_id=? AND brand=? AND version=1 FOR SHARE",
                Integer.class,tenant,brand);
        return current(brand);
    }
}
