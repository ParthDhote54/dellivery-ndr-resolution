package com.dellivery.reschedule;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RequestMapping("/api/eval/conversations")
abstract class EvaluatorController {
    record Start(String awb,String tms_api_key) {}
    record Turn(String text) {}
    record Text(String text) {}
    record Started(String conversation_id,List<Text> messages) {}
    record Messages(List<Text> messages) {}
    private final Intake intake;
    private final Reschedule workflow;
    private final ParticipantSessions sessions;
    private final Predicate<String> fixtureAllowed;
    private final String key;

    EvaluatorController(Intake intake,Reschedule workflow,ParticipantSessions sessions,String key,Predicate<String> fixtureAllowed){
        this.intake=intake;this.workflow=workflow;this.sessions=sessions;this.key=key;this.fixtureAllowed=fixtureAllowed;
    }

    @PostMapping
    ResponseEntity<Started> start(@RequestBody Start request) {
        if(request==null||!ControlledConfiguration.matches(key,request.tms_api_key())
                ||request.awb()==null||!fixtureAllowed.test(request.awb()))return ResponseEntity.status(403).build();
        return TurnDeadline.within(Duration.ofSeconds(25),()->{
            UUID id=intake.target(request.awb());
            String opening=workflow.open(id);
            if(!TurnDeadline.permits(Duration.ZERO))return ResponseEntity.status(503).build();
            var customer=workflow.customer(id);
            // A repeated start reuses the durable case and never advances its revision or opens a second message.
            String ref=sessions.issue(id,"EVALUATOR");
            return ResponseEntity.ok(new Started(ref,opening!=null&&customer.reply()!=null?List.of(new Text(opening)):List.of()));
        });
    }

    @PostMapping("/{id}/messages")
    ResponseEntity<Messages> turn(@PathVariable String id,@RequestBody Turn request) {
        if(request==null||request.text()==null||request.text().length()>500)return ResponseEntity.badRequest().build();
        return TurnDeadline.within(Duration.ofSeconds(22),()->{
            UUID caseId=sessions.resolve(id,"EVALUATOR");
            if(!fixtureAllowed.test(workflow.evaluatorFixture(caseId)))throw new Reschedule.Missing();
            Reschedule.Reply result=workflow.turn(caseId,UUID.randomUUID(),request.text(),true,EvidenceDigest.sha256(id));
            if(!TurnDeadline.permits(Duration.ZERO))return ResponseEntity.status(503).build();
            if(result==null)return ResponseEntity.ok(new Messages(List.of()));
            if(List.of("HELD","SENDING","PENDING","INCIDENT","REJECTED","CANCELLED","PROTECTED_HOLD").contains(result.status()))
                return ResponseEntity.status(409).build();
            return ResponseEntity.ok(new Messages(result.message()==null?List.of():List.of(new Text(result.message()))));
        });
    }
}
