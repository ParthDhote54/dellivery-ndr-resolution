package com.dellivery.reschedule;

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

/** An explicitly enabled, isolated synthetic demonstration. Official evaluator and TMS stay unavailable. */
@Configuration(proxyBeanMethods=false)
@Profile({"hosted","hosted-demo-test"})
@ConditionalOnProperty(name="dellivery.hosted.demo-enabled",havingValue="true")
class HostedDemoConfiguration {
    record Runtime(UUID tenant,Intake intake,CaseStore cases,Reschedule workflow,Desk desk,
                   ParticipantSessions sessions,OptOutSync optOut,TransactionTemplate tx,TransactionTemplate readTx,
                   HostedDemoGrants grants,HybridConversationService hybrid) {}

    record RuntimeFactory(JdbcTemplate jdbc, TransactionTemplate tx, TransactionTemplate readTx,
                          ProtectedData protectedData, Clock clock, SchedulingPolicy calendar) {
        SyntheticDemoTms synthetic(UUID tenant) {
            return new SyntheticDemoTms(jdbc,tx,readTx,tenant,calendar);
        }

        Runtime forTenant(UUID tenant) {
            var demo=synthetic(tenant);
            // Abandoned reservations remain held. Each synthetic tenant has its own durable budget.
            var budget=new PostgresBudget(jdbc,tx,tenant,EvidenceDigest.sha256("hosted-synthetic-demo:"+tenant));
            var cases=new CaseStore(jdbc,tenant,protectedData);
            var workflow=new Reschedule(tx,cases,calendar,demo,budget);
            return new Runtime(tenant,new Intake(jdbc,tx,demo,budget,tenant,protectedData),cases,workflow,new Desk(jdbc,tenant),
                    new ParticipantSessions(jdbc,tenant),new OptOutSync(jdbc,tx,tenant,cases,budget,demo),tx,readTx,
                    new HostedDemoGrants(jdbc,tenant),new HybridConversationService(workflow,clock));
        }
    }

    @Bean RuntimeFactory hostedRuntimeFactory(JdbcTemplate jdbc,PlatformTransactionManager manager,
            @Value("${dellivery.hosted.demo-address-key:}") String addressKey,
            @Value("${dellivery.hosted.ops-enabled:false}") boolean otherOps,
            @Value("${dellivery.controlled.enabled:false}") boolean controlled,
            @Value("${dellivery.hosted.synthetic-same-day-cutoffs:}") String syntheticCutoffs) {
        if(otherOps||controlled)throw new IllegalArgumentException("Choose only one authorized workflow profile");
        var protectedData=new ProtectedData(addressKey);
        if(!protectedData.available())throw new IllegalArgumentException("Protected demo storage requires an address key");
        Clock clock=Clock.systemUTC();
        var tx=new TransactionTemplate(manager);
        var readTx=new TransactionTemplate(manager);readTx.setReadOnly(true);readTx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var calendar=SchedulingPolicy.fromCutoffs(clock,syntheticCutoffs);
        return new RuntimeFactory(jdbc,tx,readTx,protectedData,clock,calendar);
    }

    @Bean Runtime hostedDemoRuntime(RuntimeFactory factory,@Value("${dellivery.hosted.demo-tenant}") UUID tenant,
            @Value("${dellivery.hosted.demo-eval-fixtures:false}") boolean evalFixtures) {
        factory.synthetic(tenant).initialize(evalFixtures);
        return factory.forTenant(tenant);
    }

    @Bean @Order(0)
    SecurityFilterChain demoOps(HttpSecurity http,Runtime runtime) {
        var paths=PathPatternRequestMatcher.withDefaults();
        var revoke=paths.matcher(HttpMethod.POST,"/ops/v1/session/revoke");
        return stateless(http.securityMatcher(paths.matcher("/ops/v1/**"))
                .authorizeHttpRequests(access->access.anyRequest().access((auth,context)->{
                    var request=context.getRequest();
                    boolean action=!HttpMethod.GET.matches(request.getMethod())&&!revoke.matches(request);
                    return new AuthorizationDecision(bounded(request)&&runtime.grants().allowed(request.getHeader("Authorization"),action));
                }))).build();
    }

    @Bean @Order(1)
    SecurityFilterChain demoCustomers(HttpSecurity http,HostedJudgeDemo judge) {
        return stateless(http.securityMatcher(PathPatternRequestMatcher.withDefaults().matcher("/customer/**"))
                .authorizeHttpRequests(access->access.anyRequest().access((auth,context)->{
                    var request=context.getRequest();
                    if(!bounded(request))return new AuthorizationDecision(false);
                    try{judge.customer(request.getHeader("X-Dellivery-Customer"));return new AuthorizationDecision(true);}
                    catch(Reschedule.Missing missing){return new AuthorizationDecision(false);}
                }))).build();
    }

    @Bean @Order(2)
    SecurityFilterChain demoUi(HttpSecurity http) {
        var paths=PathPatternRequestMatcher.withDefaults();
        return stateless(http.securityMatcher(paths.matcher("/ui/**"))
                .authorizeHttpRequests(access->access
                        .requestMatchers(paths.matcher(HttpMethod.GET,"/ui/**")).permitAll()
                        .requestMatchers(paths.matcher(HttpMethod.POST,"/ui/demo-session")).access((auth,context)->new AuthorizationDecision(bounded(context.getRequest())))
                        .anyRequest().denyAll())
                .headers(headers->headers.contentSecurityPolicy(csp->csp.policyDirectives(
                        "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'self'; form-action 'none'")))).build();
    }

    private static HttpSecurity stateless(HttpSecurity http){
        // Non-ambient header credentials, no cookies or form authorization.
        return http.csrf(csrf->csrf.disable()).sessionManagement(session->session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache->cache.disable()).exceptionHandling(errors->errors
                        .authenticationEntryPoint((req,res,failure)->res.setStatus(403)).accessDeniedHandler((req,res,failure)->res.setStatus(403)));
    }

    private static boolean bounded(jakarta.servlet.http.HttpServletRequest request){
        return HttpMethod.GET.matches(request.getMethod())||HttpMethod.POST.matches(request.getMethod())
                &&request.getContentLengthLong()>=0&&request.getContentLengthLong()<=4096&&request.getHeader("Transfer-Encoding")==null;
    }
}
