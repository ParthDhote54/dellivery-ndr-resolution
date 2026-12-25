package com.dellivery.reschedule;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile({"hosted","hosted-demo-test"})
@ConditionalOnProperty(name="dellivery.hosted.demo-enabled",havingValue="true")
class HostedDemoController {
    record DemoLogin(String accessCode) {}
    record DemoSession(String token,String role,int expiresInSeconds) {}
    private final HostedDemoConfiguration.Runtime runtime;
    private final String accessCode;
    HostedDemoController(HostedDemoConfiguration.Runtime runtime,
            @Value("${dellivery.hosted.demo-access-code:}") String accessCode){
        this.runtime=runtime;
        this.accessCode=accessCode==null?"":accessCode.trim();
    }

    @GetMapping("/ui/mode") Map<String,Object> mode(){
        return Map.of(
                "mode","HOSTED_SYNTHETIC",
                "llmActive",runtime.hybrid().llmActive(),
                "llmProvider",runtime.hybrid().providerName(),
                "llmModel",runtime.hybrid().modelName(),
                "telemetry",runtime.hybrid().telemetry());
    }

    @PostMapping("/ui/demo-session")
    ResponseEntity<DemoSession> demoSession(@RequestBody(required=false) DemoLogin login){
        if(accessCode.length()<16||login==null||login.accessCode()==null)return ResponseEntity.status(403).build();
        byte[] expected=accessCode.getBytes(StandardCharsets.UTF_8);
        byte[] supplied=login.accessCode().trim().getBytes(StandardCharsets.UTF_8);
        if(supplied.length>256||!MessageDigest.isEqual(expected,supplied))return ResponseEntity.status(403).build();
        String token=runtime.grants().issueDemoSession("OPS_ACTION");
        return ResponseEntity.ok(new DemoSession(token,"OPS_ACTION",HostedDemoGrants.DEMO_SESSION_SECONDS));
    }

    @PostMapping("/ops/v1/session/revoke")
    ResponseEntity<Void> revokeOpsSession(@RequestHeader("Authorization") String grant){
        runtime.grants().require(grant,false);
        runtime.grants().revoke(grant);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/ops/v1/desk") Desk.Result desk(@RequestHeader("Authorization") String grant,
            @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="") String reason,
            @RequestParam(defaultValue="") String state,@RequestParam(defaultValue="") String brand,
            @RequestParam(defaultValue="") String owner,@RequestParam(defaultValue="") String language,
            @RequestParam(defaultValue="0") int offset){
        return runtime.readTx().execute(status->{runtime.grants().require(grant,false);return runtime.desk().query(search,reason,state,brand,owner,language,offset);});
    }

    @GetMapping("/ops/v1/cases/{id}") Reschedule.View view(@RequestHeader("Authorization") String grant,@PathVariable UUID id){
        runtime.grants().require(grant,false);return runtime.workflow().view(id);
    }

    @PostMapping("/ops/v1/scans") Intake.Scan start(@RequestHeader("Authorization") String grant){
        runtime.grants().require(grant,true);return runtime.intake().start();
    }

    @PostMapping("/ops/v1/scans/{id}/next") Intake.Scan next(@RequestHeader("Authorization") String grant,@PathVariable UUID id){
        runtime.grants().require(grant,true);return runtime.intake().step(id);
    }

    @PostMapping("/ops/v1/cases/{id}/claim") ResponseEntity<Void> claim(@RequestHeader("Authorization") String grant,@PathVariable UUID id,
            @RequestBody(required=false) ControlledController.Claim request){
        runtime.grants().require(grant,true);runtime.workflow().claim(id,request==null||request.expectedEpoch()==null?0:request.expectedEpoch());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/ops/v1/cases/{id}/question") ResponseEntity<Void> question(@RequestHeader("Authorization") String grant,@PathVariable UUID id,
            @RequestBody ControlledController.Question request){
        runtime.grants().require(grant,true);
        if(request==null||request.commandId()==null)return ResponseEntity.badRequest().build();
        runtime.workflow().humanQuestion(id,request.commandId(),request.expectedEpoch(),request.expectedRevision());return ResponseEntity.noContent().build();
    }

    @PostMapping("/ops/v1/cases/{id}/reconcile") ResponseEntity<Reschedule.Reply> reconcile(@RequestHeader("Authorization") String grant,@PathVariable UUID id){
        runtime.grants().require(grant,true);return reply(runtime.workflow().reconcile(id));
    }

    @PostMapping("/ops/v1/cases/{id}/sync-opt-out") ControlledController.Sync sync(@RequestHeader("Authorization") String grant,@PathVariable UUID id){
        runtime.grants().require(grant,true);return new ControlledController.Sync(runtime.optOut().sync(id));
    }

    @PostMapping("/ops/v1/cases/{id}/customer-session") ControlledController.Token customer(@RequestHeader("Authorization") String grant,@PathVariable UUID id){
        runtime.grants().require(grant,true);runtime.workflow().open(id);
        return runtime.tx().execute(status->{
            runtime.grants().require(grant,true);var row=runtime.cases().lock(id);
            if(row.contact()==null||row.suppressed()||!row.covered())throw new Reschedule.Conflict();
            return new ControlledController.Token(runtime.sessions().issue(id,"CUSTOMER"));
        });
    }

    @GetMapping("/customer/case") Reschedule.Customer customerView(@RequestHeader("X-Dellivery-Customer") String token){
        return runtime.workflow().customer(runtime.sessions().resolve(token,"CUSTOMER"),EvidenceDigest.sha256(token));
    }

    @PostMapping("/customer/turns") ResponseEntity<Reschedule.Reply> customerTurn(@RequestHeader("X-Dellivery-Customer") String token,
            @RequestBody ControlledController.Turn turn){
        if(!ControlledController.valid(turn))return ResponseEntity.badRequest().build();
        UUID id=runtime.sessions().resolve(token,"CUSTOMER");
        return reply(runtime.hybrid().handleCustomerTurn(id,turn.commandId(),turn.text(),EvidenceDigest.sha256(token)));
    }

    @PostMapping("/customer/revoke") ResponseEntity<Void> revoke(@RequestHeader("X-Dellivery-Customer") String token){
        runtime.hybrid().clearSession(EvidenceDigest.sha256(token));
        runtime.sessions().revoke(token,"CUSTOMER");return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<Reschedule.Reply> reply(Reschedule.Reply reply){return reply==null?ResponseEntity.noContent().build():ResponseEntity.ok(reply);}
}
