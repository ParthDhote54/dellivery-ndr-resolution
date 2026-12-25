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

    @Bean Runtime hostedDemoRuntime(JdbcTemplate jdbc,PlatformTransactionManager manager,
            @Value("${dellivery.hosted.demo-tenant}") UUID tenant,
            @Value("${dellivery.hosted.demo-address-key:}") String addressKey,
            @Value("${dellivery.hosted.demo-eval-fixtures:false}") boolean evalFixtures,
            @Value("${dellivery.hosted.ops-enabled:false}") boolean otherOps,
            @Value("${dellivery.controlled.enabled:false}") boolean controlled,
            @Value("${dellivery.hosted.llm.enabled:false}") boolean llmEnabled,
            @Value("${dellivery.hosted.llm.api-key:}") String llmKey,
            @Value("${dellivery.hosted.llm.model:gemini-3.1-flash-lite}") String llmModel,
            @Value("${dellivery.hosted.llm.fallback-model:gemini-3.5-flash-lite}") String llmFallbackModel,
            @Value("${dellivery.hosted.llm.max-calls-per-day:400}") int llmMaxCalls,
            @Value("${dellivery.hosted.llm.min-interval-ms:1200}") long llmMinIntervalMs,
            @Value("${dellivery.hosted.llm.timeout-seconds:10}") int llmTimeoutSeconds) {
        if(otherOps||controlled)throw new IllegalArgumentException("Choose only one authorized workflow profile");
        var protectedData=new ProtectedData(addressKey);
        if(!protectedData.available())throw new IllegalArgumentException("Protected demo storage requires an address key");
        Clock clock=Clock.systemUTC();
        var tx=new TransactionTemplate(manager);
        var readTx=new TransactionTemplate(manager);readTx.setReadOnly(true);readTx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var demo=new SyntheticDemoTms(jdbc,tx,readTx,tenant,clock);demo.initialize(evalFixtures);
        // A lost launch reservation remains held. No filesystem replacement or lease permits automatic retirement.
        var budget=new PostgresBudget(jdbc,tx,tenant,EvidenceDigest.sha256("hosted-synthetic-demo:"+tenant));
        var cases=new CaseStore(jdbc,tenant,protectedData);
        var workflow=new Reschedule(tx,cases,new SchedulingPolicy(clock),demo,budget);
        ConversationalLlm llm=(llmEnabled&&llmKey!=null&&!llmKey.isBlank())
                ?new GeminiConversationalLlm(new GeminiConversationalLlm.Settings(
                        true,llmKey,llmModel,llmFallbackModel,llmMaxCalls,llmMinIntervalMs,llmTimeoutSeconds),clock)
                :ConversationalLlm.DISABLED;
        var hybrid=new HybridConversationService(workflow,cases,llm,clock);
        return new Runtime(tenant,new Intake(jdbc,tx,demo,budget,tenant,protectedData),cases,workflow,new Desk(jdbc,tenant),
                new ParticipantSessions(jdbc,tenant),new OptOutSync(jdbc,tx,tenant,cases,budget,demo),tx,readTx,
                new HostedDemoGrants(jdbc,tenant),hybrid);
    }

    @Bean @Order(0)
    SecurityFilterChain demoOps(HttpSecurity http,Runtime runtime) {
        var paths=PathPatternRequestMatcher.withDefaults();
        return stateless(http.securityMatcher(paths.matcher("/ops/v1/**"))
                .authorizeHttpRequests(access->access.anyRequest().access((auth,context)->{
                    var request=context.getRequest();
                    return new AuthorizationDecision(bounded(request)&&runtime.grants().allowed(request.getHeader("Authorization"),!HttpMethod.GET.matches(request.getMethod())));
                }))).build();
    }

    @Bean @Order(1)
    SecurityFilterChain demoCustomers(HttpSecurity http,Runtime runtime) {
        return stateless(http.securityMatcher(PathPatternRequestMatcher.withDefaults().matcher("/customer/**"))
                .authorizeHttpRequests(access->access.anyRequest().access((auth,context)->{
                    var request=context.getRequest();
                    if(!bounded(request))return new AuthorizationDecision(false);
                    try{runtime.sessions().resolve(request.getHeader("X-Dellivery-Customer"),"CUSTOMER");return new AuthorizationDecision(true);}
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
