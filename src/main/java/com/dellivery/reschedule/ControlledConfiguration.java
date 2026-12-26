package com.dellivery.reschedule;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods=false)
@Profile("!hosted")
@ConditionalOnProperty(name="dellivery.controlled.enabled",havingValue="true")
class ControlledConfiguration {
    record Slice(Intake intake,CaseStore cases,Reschedule workflow,HttpTms transport,
                 OptOutSync optOut,ReminderWork reminder,Desk desk,ParticipantSessions sessions,
                 TransactionTemplate tx,TransactionTemplate readTx,LocalProcessFence fence) implements AutoCloseable {
        public void close(){try{transport.close();}finally{fence.close();}}
    }

    @Bean
    Slice controlledSlice(JdbcTemplate jdbc,PlatformTransactionManager manager,
                          @Value("${dellivery.controlled.tenant}") UUID tenant,
                          @Value("${dellivery.controlled.origin}") URI origin,
                          @Value("${dellivery.controlled.tms-key}") String key,
                          @Value("${dellivery.controlled.address-key:}") String addressKey,
                          @Value("${dellivery.controlled.reminder-minutes:30}") int reminderMinutes,
                          @Value("${dellivery.controlled.handoff-minutes:60}") int handoffMinutes,
                          @Value("${server.address}") String serverAddress) {
        if(!"127.0.0.1".equals(serverAddress))throw new IllegalArgumentException("Controlled routes require a loopback bind");
        Clock clock=Clock.systemUTC();
        var protectedData=new ProtectedData(addressKey);
        var tms=new HttpTms(origin,key,clock);
        String fingerprint=EvidenceDigest.sha256(key);
        LocalProcessFence fence;
        try {fence=new LocalProcessFence(fingerprint,Path.of(".runtime","locks"));}
        catch(RuntimeException unavailable){tms.close();throw unavailable;}
        try {
            jdbc.update("INSERT INTO tenant(id) VALUES (?) ON CONFLICT DO NOTHING",tenant);
            BrandPolicies.ensure(jdbc,tenant);
            var tx=new TransactionTemplate(manager);
            var readTx=new TransactionTemplate(manager);
            readTx.setReadOnly(true);readTx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
            var budget=new PostgresBudget(jdbc,tx,tenant,fingerprint,fence);
            budget.recoverAbandonedLaunch();
            var cases=new CaseStore(jdbc,tenant,protectedData);
            var workflow=new Reschedule(tx,cases,new SchedulingPolicy(clock),tms,budget,reminderMinutes);
            var optOut=new OptOutSync(jdbc,tx,tenant,cases,budget,tms);
            return new Slice(new Intake(jdbc,tx,tms,budget,tenant,protectedData),cases,workflow,tms,optOut,
                    new ReminderWork(jdbc,tx,tenant,cases,workflow,optOut,reminderMinutes,handoffMinutes),
                    new Desk(jdbc,tenant),new ParticipantSessions(jdbc,tenant),tx,readTx,fence);
        } catch(RuntimeException failure){tms.close();fence.close();throw failure;}
    }

    @Bean(destroyMethod="close")
    @ConditionalOnProperty(name="dellivery.controlled.worker-enabled",havingValue="true")
    WorkerLoop localWorker(Slice slice){return new WorkerLoop(slice.reminder());}

    @Bean
    @Order(1)
    SecurityFilterChain localCommands(HttpSecurity http,
                                     @Value("${dellivery.controlled.command-grant}") String grant,
                                     @Value("${dellivery.controlled.tms-key}") String tmsKey) {
        if(!grant.matches("[a-zA-Z0-9_-]{24,128}")||grant.equals(tmsKey))throw new IllegalArgumentException("Invalid controlled command grant");
        var paths=PathPatternRequestMatcher.withDefaults();
        return stateless(http.securityMatcher(paths.matcher("/local/**"))
                .authorizeHttpRequests(access->access.anyRequest().access((auth,context)->{
                    var request=context.getRequest();
                    return new AuthorizationDecision(bounded(request)&&matches(grant,request.getHeader("X-Dellivery-Grant")));
                }))).build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain customerCommands(HttpSecurity http,Slice slice) {
        return stateless(http.securityMatcher(PathPatternRequestMatcher.withDefaults().matcher("/customer/**"))
                .authorizeHttpRequests(access->access.anyRequest().access((auth,context)->{
                    var request=context.getRequest();
                    try {
                        if(!bounded(request))return new AuthorizationDecision(false);
                        slice.sessions().resolve(request.getHeader("X-Dellivery-Customer"),"CUSTOMER");
                        return new AuthorizationDecision(true);
                    }catch(Reschedule.Missing missing){return new AuthorizationDecision(false);}
                }))).build();
    }

    @Bean
    @Order(3)
    @ConditionalOnProperty(name="dellivery.controlled.evaluator-enabled",havingValue="true")
    SecurityFilterChain evaluatorCommands(HttpSecurity http) {
        return evaluatorFilter(http);
    }

    static SecurityFilterChain evaluatorFilter(HttpSecurity http) {
        return stateless(http.securityMatcher(PathPatternRequestMatcher.withDefaults().matcher("/api/eval/**"))
                .authorizeHttpRequests(access->access.anyRequest().access((auth,context)->{
                    var request=context.getRequest();
                    return new AuthorizationDecision(HttpMethod.POST.matches(request.getMethod())&&bounded(request));
                }))).build();
    }

    @Bean
    @Order(4)
    SecurityFilterChain staticUi(HttpSecurity http) {
        return http.securityMatcher(PathPatternRequestMatcher.withDefaults().matcher("/ui/**"))
                .authorizeHttpRequests(access->access.requestMatchers(
                        PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET,"/ui/**")).permitAll().anyRequest().denyAll())
                .headers(headers->headers.contentSecurityPolicy(csp->csp.policyDirectives(
                        "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'self'; form-action 'none'")))
                .sessionManagement(session->session.sessionCreationPolicy(SessionCreationPolicy.STATELESS)).build();
    }

    private static HttpSecurity stateless(HttpSecurity http) {
        // Custom headers, JSON credentials and opaque references are non-ambient authority. Cookies are unused.
        return http.csrf(csrf->csrf.disable()).sessionManagement(session->session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache->cache.disable())
                .exceptionHandling(errors->errors.authenticationEntryPoint((req,res,failure)->res.setStatus(403))
                        .accessDeniedHandler((req,res,failure)->res.setStatus(403)));
    }
    private static boolean bounded(jakarta.servlet.http.HttpServletRequest request) {
        return HttpMethod.GET.matches(request.getMethod())||HttpMethod.POST.matches(request.getMethod())
                &&request.getContentLengthLong()>=0&&request.getContentLengthLong()<=4096&&request.getHeader("Transfer-Encoding")==null;
    }
    static boolean matches(String expected,String supplied) {
        return supplied!=null&&supplied.length()<=128&&MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                supplied.getBytes(StandardCharsets.UTF_8));
    }
}
