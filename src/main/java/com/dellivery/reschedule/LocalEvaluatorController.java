package com.dellivery.reschedule;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("!hosted")
@ConditionalOnProperty(name={"dellivery.controlled.enabled","dellivery.controlled.evaluator-enabled"},havingValue="true")
final class LocalEvaluatorController extends EvaluatorController {
    LocalEvaluatorController(ControlledConfiguration.Slice slice,@Value("${dellivery.controlled.tms-key}") String key){
        super(slice.intake(),slice.workflow(),slice.sessions(),key,fixture->fixture.matches("SYN-[0-9]{1,20}"));
    }
}
