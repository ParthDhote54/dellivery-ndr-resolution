package com.dellivery.reschedule;

import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/local")
@Profile("!hosted")
@ConditionalOnProperty(name="dellivery.controlled.enabled",havingValue="true")
class ControlledController {
    record Turn(UUID commandId,String text) {}
    record Claim(Integer expectedEpoch) {}
    record Question(UUID commandId,int expectedEpoch,int expectedRevision) {}
    record Token(String token) {}
    record Sync(String status) {}
    record BrandChange(int expectedVersion,List<String> actions,List<String> languages,String tone) {}
    private final ControlledConfiguration.Slice slice;
    ControlledController(ControlledConfiguration.Slice slice){this.slice=slice;}

    @PostMapping("/scans")
    Intake.Scan start(){return slice.intake().start();}
    @PostMapping("/scans/{id}/next")
    Intake.Scan next(@PathVariable UUID id){return slice.intake().step(id);}
    @GetMapping("/cases")
    List<CaseStore.CaseReference> cases(@RequestParam(defaultValue="00000000-0000-0000-0000-000000000000") UUID after){
        return slice.cases().cases(after);
    }
    @GetMapping("/desk")
    Desk.Result desk(@RequestParam(defaultValue="") String search,@RequestParam(defaultValue="") String reason,
                     @RequestParam(defaultValue="") String state,@RequestParam(defaultValue="") String brand,
                     @RequestParam(defaultValue="") String owner,@RequestParam(defaultValue="") String language,
                     @RequestParam(defaultValue="0") int offset){
        return slice.readTx().execute(status->slice.desk().query(search,reason,state,brand,owner,language,offset));
    }
    @GetMapping("/cases/{id}")
    Reschedule.View view(@PathVariable UUID id){return slice.workflow().view(id);}
    @PostMapping(path="/cases/{id}/turns",consumes="application/json")
    ResponseEntity<Reschedule.Reply> turn(@PathVariable UUID id,@RequestBody Turn turn) {
        if(!valid(turn))return ResponseEntity.badRequest().build();
        return response(slice.workflow().turn(id,turn.commandId(),turn.text(),false));
    }
    @PostMapping("/cases/{id}/claim")
    ResponseEntity<Void> claim(@PathVariable UUID id,@RequestBody(required=false) Claim request) {
        slice.workflow().claim(id,request==null||request.expectedEpoch()==null?0:request.expectedEpoch());
        return ResponseEntity.noContent().build();
    }
    @PostMapping("/cases/{id}/reconcile")
    ResponseEntity<Reschedule.Reply> reconcile(@PathVariable UUID id){return response(slice.workflow().reconcile(id));}
    @PostMapping("/cases/{id}/question")
    ResponseEntity<Void> question(@PathVariable UUID id,@RequestBody Question request){
        if(request.commandId()==null)return ResponseEntity.badRequest().build();
        slice.workflow().humanQuestion(id,request.commandId(),request.expectedEpoch(),request.expectedRevision());
        return ResponseEntity.noContent().build();
    }
    @PostMapping("/cases/{id}/sync-opt-out")
    Sync sync(@PathVariable UUID id){return new Sync(slice.optOut().sync(id));}
    @PostMapping("/cases/{id}/customer-session")
    Token customer(@PathVariable UUID id) {
        slice.workflow().open(id);
        var row=slice.cases().find(id);
        if(row.contact()==null||row.suppressed()||!row.covered())throw new Reschedule.Conflict();
        return new Token(slice.sessions().issue(id,"CUSTOMER"));
    }
    @GetMapping("/brands")
    List<BrandPolicies.Policy> brands(){return slice.cases().policies.currentAll();}
    @PostMapping("/brands/{brand}")
    ResponseEntity<Void> narrow(@PathVariable String brand,@RequestBody BrandChange request){
        if(!List.of("STANDARD","RESTRICTED").contains(brand))throw new Reschedule.Missing();
        slice.tx().executeWithoutResult(status->slice.cases().policies.narrow(brand,request.expectedVersion(),
                request.actions(),request.languages(),request.tone()));
        return ResponseEntity.noContent().build();
    }
    @PostMapping("/work/tick")
    ResponseEntity<Void> tick(){slice.reminder().tick();return ResponseEntity.noContent().build();}
    static boolean valid(Turn turn){return turn!=null&&turn.commandId()!=null&&turn.text()!=null&&turn.text().length()<=500;}
    private static ResponseEntity<Reschedule.Reply> response(Reschedule.Reply reply){
        return reply==null?ResponseEntity.noContent().build():ResponseEntity.ok(reply);
    }
}
