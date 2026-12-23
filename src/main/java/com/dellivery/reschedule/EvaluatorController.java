package com.dellivery.reschedule;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/eval/conversations")
@Profile("!hosted")
@ConditionalOnProperty(name={"dellivery.controlled.enabled","dellivery.controlled.evaluator-enabled"},havingValue="true")
class EvaluatorController {
    record Start(String awb,String tms_api_key) {}
    record Turn(String text) {}
    record Text(String text) {}
    record Started(String conversation_id,List<Text> messages) {}
    record Messages(List<Text> messages) {}
    private final ControlledConfiguration.Slice slice;
    private final String key;

    EvaluatorController(ControlledConfiguration.Slice slice,@Value("${dellivery.controlled.tms-key}") String key){
        this.slice=slice;this.key=key;
    }

    @PostMapping
    ResponseEntity<Started> start(@RequestBody Start request) {
        if(request==null||!ControlledConfiguration.matches(key,request.tms_api_key())
                ||request.awb()==null||!request.awb().matches("SYN-[0-9]{1,20}"))return ResponseEntity.status(403).build();
        return TurnDeadline.within(Duration.ofSeconds(25),()->{
            UUID id=slice.intake().target(request.awb());
            String opening=slice.workflow().open(id);
            if(!TurnDeadline.permits(Duration.ZERO))return ResponseEntity.status(503).build();
            var customer=slice.workflow().customer(id);
            // A repeated start reuses the durable case and never advances its revision or opens a second message.
            String ref=slice.sessions().issue(id,"EVALUATOR");
            return ResponseEntity.ok(new Started(ref,opening!=null&&customer.reply()!=null?List.of(new Text(opening)):List.of()));
        });
    }

    @PostMapping("/{id}/messages")
    ResponseEntity<Messages> turn(@PathVariable String id,@RequestBody Turn request) {
        if(request==null||request.text()==null||request.text().length()>500)return ResponseEntity.badRequest().build();
        return TurnDeadline.within(Duration.ofSeconds(22),()->{
            UUID caseId=slice.sessions().resolve(id,"EVALUATOR");
            Reschedule.Reply result=slice.workflow().turn(caseId,UUID.randomUUID(),request.text(),true,EvidenceDigest.sha256(id));
            if(!TurnDeadline.permits(Duration.ZERO))return ResponseEntity.status(503).build();
            if(result==null)return ResponseEntity.ok(new Messages(List.of()));
            if(List.of("HELD","SENDING","PENDING","INCIDENT","REJECTED","CANCELLED","PROTECTED_HOLD").contains(result.status()))
                return ResponseEntity.status(409).build();
            return ResponseEntity.ok(new Messages(result.message()==null?List.of():List.of(new Text(result.message()))));
        });
    }
}
