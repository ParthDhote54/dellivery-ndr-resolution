package com.dellivery.reschedule;

import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.RestController;

/** This profile has no official TMS credentials or transport. */
@RestController
@Profile("hosted-evaluator-rehearsal & (hosted | hosted-demo-test)")
@ConditionalOnProperty(name={"dellivery.hosted.demo-enabled","dellivery.hosted.evaluator-rehearsal-enabled"},havingValue="true")
final class HostedEvaluatorRehearsalController extends EvaluatorController {
    HostedEvaluatorRehearsalController(HostedDemoConfiguration.Runtime runtime,
            @Value("${dellivery.hosted.evaluator-rehearsal-key:}") String key,
            @Value("${dellivery.hosted.evaluator-rehearsal-fixtures:}") String configured,
            @Value("${dellivery.hosted.demo-access-code:}") String demoCode){
        super(runtime.intake(),runtime.workflow(),runtime.sessions(),rehearsalKey(key,demoCode),
                allowedFixtures(configured)::contains);
    }

    @Bean
    @Order(3)
    SecurityFilterChain hostedEvaluatorRehearsalCommands(HttpSecurity http) {
        return ControlledConfiguration.evaluatorFilter(http);
    }

    private static String rehearsalKey(String key,String demoCode) {
        if(!key.matches("[A-Za-z0-9_-]{24,128}")||ControlledConfiguration.matches(key,demoCode))
            throw new IllegalArgumentException("Set a separate synthetic evaluator rehearsal credential");
        return key;
    }

    private static Set<String> allowedFixtures(String configured) {
        Set<String> fixtures=Set.of(configured.split(",",-1));
        if(fixtures.size()>20||fixtures.stream().anyMatch(fixture->!fixture.matches("SYN-[0-9]{1,20}")))
            throw new IllegalArgumentException("List 1 to 20 explicit synthetic evaluator fixtures");
        return fixtures;
    }
}
