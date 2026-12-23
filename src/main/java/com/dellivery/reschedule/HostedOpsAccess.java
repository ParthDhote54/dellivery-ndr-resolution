package com.dellivery.reschedule;

import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

/** Read-only operator access. Provisioning and hosted mutation remain separately gated. */
@Configuration(proxyBeanMethods=false)
@Profile({"hosted","hosted-security-test"})
@ConditionalOnProperty(name="dellivery.hosted.ops-enabled",havingValue="true")
class HostedOpsAccess {
    @Bean
    @Order(0)
    SecurityFilterChain hostedOps(HttpSecurity http) {
        var paths=PathPatternRequestMatcher.withDefaults();
        return http.securityMatcher(paths.matcher("/ops/v1/**"))
                .authorizeHttpRequests(access->access.requestMatchers(paths.matcher(HttpMethod.GET,"/ops/v1/desk"))
                        .permitAll().anyRequest().denyAll())
                .sessionManagement(session->session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache->cache.disable())
                .exceptionHandling(errors->errors.authenticationEntryPoint((req,res,failure)->res.setStatus(403))
                        .accessDeniedHandler((req,res,failure)->res.setStatus(403)))
                .build();
    }
}

@RestController
@Profile({"hosted","hosted-security-test"})
@ConditionalOnProperty(name="dellivery.hosted.ops-enabled",havingValue="true")
@RequestMapping("/ops/v1")
class HostedOpsController {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate readTx;

    HostedOpsController(JdbcTemplate jdbc,PlatformTransactionManager manager) {
        this.jdbc=jdbc;
        this.readTx=new TransactionTemplate(manager);
        readTx.setReadOnly(true);
        readTx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    @GetMapping("/desk")
    ResponseEntity<Desk.Result> desk(@RequestHeader(value="Authorization",required=false) String authorization,
            @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="") String reason,
            @RequestParam(defaultValue="") String state,@RequestParam(defaultValue="") String brand,
            @RequestParam(defaultValue="") String owner,@RequestParam(defaultValue="") String language,
            @RequestParam(defaultValue="0") int offset) {
        if(authorization==null||!authorization.matches("Bearer [A-Za-z0-9_-]{43}"))return forbidden();
        String hash=EvidenceDigest.sha256(authorization.substring(7));
        return readTx.execute(status->{
            var tenant=jdbc.query("""
                    SELECT s.tenant_id FROM ops_read_session s JOIN ops_membership m
                    ON (s.tenant_id,s.principal_id)=(m.tenant_id,m.principal_id)
                    WHERE s.token_hash=? AND NOT s.revoked AND s.expires_at>clock_timestamp()
                    AND m.active AND m.role='OPS_VIEW'
                    """,(r,n)->r.getObject(1,UUID.class),hash).stream().findFirst();
            if(tenant.isEmpty())return forbidden();
            var result=new Desk(jdbc,tenant.get()).query(search,reason,state,brand,owner,language,offset);
            return ResponseEntity.ok().header("Cache-Control","no-store").body(result);
        });
    }

    private static ResponseEntity<Desk.Result> forbidden(){return ResponseEntity.status(403).build();}
}
