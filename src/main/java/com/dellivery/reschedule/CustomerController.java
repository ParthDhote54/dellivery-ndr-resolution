package com.dellivery.reschedule;

import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/customer")
@Profile("!hosted")
@ConditionalOnProperty(name="dellivery.controlled.enabled",havingValue="true")
class CustomerController {
    private final ControlledConfiguration.Slice slice;
    CustomerController(ControlledConfiguration.Slice slice){this.slice=slice;}
    @GetMapping("/case")
    Reschedule.Customer view(@RequestHeader("X-Dellivery-Customer") String token) {
        return slice.workflow().customer(slice.sessions().resolve(token,"CUSTOMER"),EvidenceDigest.sha256(token));
    }
    @PostMapping("/turns")
    ResponseEntity<Reschedule.Reply> turn(@RequestHeader("X-Dellivery-Customer") String token,
                                         @RequestBody ControlledController.Turn turn) {
        if(!ControlledController.valid(turn))return ResponseEntity.badRequest().build();
        UUID id=slice.sessions().resolve(token,"CUSTOMER");
        Reschedule.Reply result=slice.workflow().customerTurn(id,turn.commandId(),turn.text(),EvidenceDigest.sha256(token));
        return result==null?ResponseEntity.noContent().build():ResponseEntity.ok(result);
    }
    @PostMapping("/revoke")
    ResponseEntity<Void> revoke(@RequestHeader("X-Dellivery-Customer") String token){
        slice.sessions().revoke(token,"CUSTOMER");return ResponseEntity.noContent().build();
    }
}
