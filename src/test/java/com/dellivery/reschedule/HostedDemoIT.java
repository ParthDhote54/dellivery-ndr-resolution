package com.dellivery.reschedule;

import com.dellivery.DelliveryApplication;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.ConfigurableWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HostedDemoIT {
    private static final JsonMapper JSON=JsonMapper.builder().build();

    @Test void competitionCodeIssuesRevocableViewsAndIsolatedFreshCustomerSessions() throws Exception {
        UUID host=UUID.randomUUID();
        String key=Base64.getEncoder().encodeToString(randomBytes());
        String operatorCode="test-staff-access-code-12345";
        String code="judge-"+Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes());
        String exchange="/ui/demo-session";
        try(var client=HttpClient.newHttpClient();var app=start(host,key,operatorCode,false,false,"",
                "--dellivery.hosted.judge-access-code="+code,"--dellivery.hosted.judge-access-until=2099-12-27T00:00:00Z")){
            var jdbc=app.getBean(JdbcTemplate.class);
            assertThat(request(client,app,"POST",exchange,null,null,Map.of("accessCode","wrong","portal","CUSTOMER")).statusCode()).isEqualTo(403);
            assertThat(request(client,app,"POST",exchange,null,null,Map.of("accessCode",operatorCode,"portal","CUSTOMER")).statusCode()).isEqualTo(403);
            var ops=Map.of("accessCode",code,"portal","OPERATIONS");
            var viewResponse=request(client,app,"POST",exchange,null,null,ops);
            assertThat(viewResponse.statusCode()).isEqualTo(200);
            assertThat(viewResponse.headers().firstValue("Cache-Control")).contains("no-store");
            var view=JSON.readTree(viewResponse.body());
            assertThat(view.path("role").asString()).isEqualTo("OPS_VIEW");
            String operator=view.path("token").asString();
            assertThat(request(client,app,"GET","/ops/v1/desk",operator,null,null).statusCode()).isEqualTo(200);
            assertThat(request(client,app,"POST","/ops/v1/scans",operator,null,Map.of()).statusCode()).isEqualTo(403);
            assertThat(request(client,app,"GET","/customer/case",null,operator,null).statusCode()).isEqualTo(403);
            assertThat(request(client,app,"POST","/ops/v1/session/revoke",operator,null,Map.of()).statusCode()).isEqualTo(204);
            assertThat(request(client,app,"GET","/ops/v1/desk",operator,null,null).statusCode()).isEqualTo(403);
            for(int i=1;i<12;i++)assertThat(request(client,app,"POST",exchange,null,null,ops).statusCode()).isEqualTo(200);
            assertThat(request(client,app,"POST",exchange,null,null,ops).statusCode()).isEqualTo(429);

            var exchangeCustomer=Map.of("accessCode",code,"portal","CUSTOMER");
            try(var pool=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()){
                var first=pool.submit(()->request(client,app,"POST",exchange,null,null,exchangeCustomer));
                var second=pool.submit(()->request(client,app,"POST",exchange,null,null,exchangeCustomer));
                var a=first.get();
                var b=second.get();
                assertThat(a.statusCode()).isEqualTo(200);
                assertThat(b.statusCode()).isEqualTo(200);
                var participant=JSON.readTree(a.body());
                assertThat(participant.path("role").asString()).isEqualTo("CUSTOMER");
                assertThat(participant.path("expiresInSeconds").asInt()).isEqualTo(1800);
                String alice=participant.path("token").asString();
                String bob=JSON.readTree(b.body()).path("token").asString();
                assertThat(alice).isNotEqualTo(bob).isNotEqualTo(operator);
                var sessions=jdbc.queryForList("""
                        SELECT p.tenant_id,p.case_id FROM participant_session p JOIN demo_tenant d USING (tenant_id)
                        WHERE d.judge_host_tenant=? AND p.purpose='CUSTOMER'
                          AND p.expires_at BETWEEN clock_timestamp()+interval '29 minutes' AND clock_timestamp()+interval '30 minutes'
                        """,host);
                assertThat(sessions).hasSize(2);
                assertThat(sessions.stream().map(row->row.get("tenant_id")).distinct().count()).isEqualTo(2);
                assertThat(sessions.stream().map(row->row.get("case_id")).distinct().count()).isEqualTo(2);
                assertThat(request(client,app,"GET","/ops/v1/desk",alice,null,null).statusCode()).isEqualTo(403);
                assertThat(request(client,app,"GET","/customer/case",null,alice,null).body()).contains("delivery window");
                assertThat(turn(client,app,alice,"STOP").statusCode()).isEqualTo(204);
                assertThat(request(client,app,"GET","/customer/case",null,bob,null).body()).contains("delivery window");
                assertThat(request(client,app,"POST","/customer/revoke",null,alice,Map.of()).statusCode()).isEqualTo(204);
                assertThat(request(client,app,"GET","/customer/case",null,alice,null).statusCode()).isEqualTo(403);
                jdbc.update("UPDATE participant_session SET expires_at=clock_timestamp()-interval '1 second' WHERE token_hash=?",EvidenceDigest.sha256(bob));
                assertThat(request(client,app,"GET","/customer/case",null,bob,null).statusCode()).isEqualTo(403);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM ndr_case WHERE tenant_id=?",Integer.class,host)).isZero();
            }
        }
    }

    @Test void simulatorEnforcesSameDayCutoffAtEffectCommitAndRetainsIdenticalRequest() {
        UUID tenant=UUID.randomUUID();
        var current=new AtomicReference<>(Instant.parse("2026-12-22T03:29:59Z"));
        InstantSource clock=current::get;
        var calendar=SchedulingPolicy.fromCutoffs(clock.withZone(ZoneOffset.UTC),"morning=09:00");
        try(var app=start(tenant,Base64.getEncoder().encodeToString(randomBytes()))){
            var jdbc=app.getBean(JdbcTemplate.class);
            var runtime=app.getBean(HostedDemoConfiguration.Runtime.class);
            var tms=new SyntheticDemoTms(jdbc,runtime.tx(),runtime.readTx(),tenant,calendar);
            var choice=new SchedulingPolicy.Choice(LocalDate.parse("2026-12-22"),SchedulingPolicy.Slot.MORNING);
            UUID first=UUID.randomUUID(),second=UUID.randomUUID();
            tms.mutate("SYN-1",first,ActionChoice.Kind.REATTEMPT,choice.body());
            current.set(Instant.parse("2026-12-22T03:30:00Z"));
            tms.mutate("SYN-1",first,ActionChoice.Kind.REATTEMPT,choice.body());
            assertThatThrownBy(()->tms.mutate("SYN-2",second,ActionChoice.Kind.REATTEMPT,choice.body()))
                    .isInstanceOf(TmsPort.Failure.class);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM demo_effect WHERE tenant_id=? AND kind='REATTEMPT'",
                    Integer.class,tenant)).isEqualTo(1);
        }
    }

    @Test void evaluatorRehearsalRequiresExplicitProfileAndKeepsAccessScopedToSyntheticFixtures() throws Exception {
        UUID tenant=UUID.randomUUID();
        String addressKey=Base64.getEncoder().encodeToString(randomBytes());
        String judgeKey=Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes());
        String path="/api/eval/conversations";
        var payload=Map.of("awb","SYN-1","tms_api_key",judgeKey);
        try(var client=HttpClient.newHttpClient();
            var locked=start(tenant,addressKey,"",false,false,judgeKey)){
            assertThat(request(client,locked,"POST",path,null,null,payload).statusCode()).isEqualTo(403);
        }
        try(var client=HttpClient.newHttpClient();var app=start(tenant,addressKey,"",false,true,judgeKey)){
            var jdbc=app.getBean(JdbcTemplate.class);
            var runtime=app.getBean(HostedDemoConfiguration.Runtime.class);
            assertThat(request(client,app,"POST",path,null,null,Map.of("awb","SYN-1","tms_api_key","wrong")).statusCode()).isEqualTo(403);
            assertThat(request(client,app,"POST",path,null,null,Map.of("awb","SYN-2","tms_api_key",judgeKey)).statusCode()).isEqualTo(403);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM ndr_case WHERE tenant_id=?",Integer.class,tenant)).isZero();
            var response=request(client,app,"POST",path,null,null,payload);
            assertThat(response.statusCode()).isEqualTo(200);
            var start=JSON.readTree(response.body());
            assertThat(start.propertyNames()).containsExactlyInAnyOrder("conversation_id","messages");
            assertThat(start.path("messages").get(0).path("text").asString()).contains("விநியோகத்திற்கு");
            String token=start.path("conversation_id").asString();
            String turnPath=path+"/"+token+"/messages";
            assertThat(request(client,app,"GET","/customer/case",null,token,null).statusCode()).isEqualTo(403);
            UUID caseId=runtime.sessions().resolve(token,"EVALUATOR");
            String customer=runtime.sessions().issue(caseId,"CUSTOMER");
            assertThat(request(client,app,"POST",path+"/"+customer+"/messages",null,null,Map.of("text","stop")).statusCode()).isEqualTo(404);

            var day=LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(1);
            if(day.getDayOfWeek()==java.time.DayOfWeek.SUNDAY)day=day.plusDays(1);
            var first=request(client,app,"POST",turnPath,null,null,Map.of("text",day+" மாலை"));
            assertThat(first.statusCode()).isEqualTo(200);
            assertThat(first.body()).contains(day.toString(),"மாலை");
            for(int i=0;i<2;i++){
                var confirmed=request(client,app,"POST",turnPath,null,null,Map.of("text","confirm 1 "+day+" evening"));
                assertThat(confirmed.statusCode()).isEqualTo(200);
                assertThat(JSON.readTree(confirmed.body()).propertyNames()).containsExactly("messages");
            }
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM demo_effect e JOIN shipment_action a ON (e.tenant_id,e.request_id)=(a.tenant_id,a.id)
                    WHERE e.tenant_id=? AND e.kind='REATTEMPT' AND e.slot='evening' AND a.state='VERIFIED' AND a.evidence_count=1
                    """,Integer.class,tenant)).isEqualTo(1);
            for(String text:java.util.List.of("STOP","confirm 1 "+day+" evening")){
                var quiet=request(client,app,"POST",turnPath,null,null,Map.of("text",text));
                assertThat(quiet.statusCode()).isEqualTo(200);
                assertThat(JSON.readTree(quiet.body())).isEqualTo(JSON.readTree("{\"messages\":[]}"));
            }
            assertThat(jdbc.queryForObject("SELECT count(*) FROM demo_effect WHERE tenant_id=?",Integer.class,tenant)).isEqualTo(1);
            jdbc.update("UPDATE participant_session SET revoked=true WHERE token_hash=?",EvidenceDigest.sha256(token));
            assertThat(request(client,app,"POST",turnPath,null,null,Map.of("text","hello")).statusCode()).isEqualTo(404);
        }
    }

    @Test void hostedSyntheticWorkflowUsesScopedRolesAndRetainsItsIndependentEffectsAcrossRestart() throws Exception {
        assertThat(System.getenv("DELLIVERY_DB_NAME")).isEqualTo("dellivery_it");
        UUID tenant=UUID.randomUUID();String key=Base64.getEncoder().encodeToString(randomBytes());
        String action=Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes());
        String view=Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes());
        UUID caseId;
        try(var client=HttpClient.newHttpClient()){
            try(var app=start(tenant,key)){
                var jdbc=app.getBean(JdbcTemplate.class);
                provision(jdbc,tenant,action,"OPS_ACTION");provision(jdbc,tenant,view,"OPS_VIEW");
                var mode=JSON.readTree(request(client,app,"GET","/ui/mode",null,null,null).body());
                assertThat(mode.path("mode").asString()).isEqualTo("HOSTED_SYNTHETIC");
                assertThat(mode.path("llmActive").asBoolean()).isFalse();
                assertThat(request(client,app,"POST","/ui/demo-session",null,null,Map.of("accessCode","wrong-code-1234567890")).statusCode()).isEqualTo(403);
                assertThat(request(client,app,"GET","/ops/v1/desk",null,null,null).statusCode()).isEqualTo(403);
                assertThat(request(client,app,"GET","/local/desk",action,null,null).statusCode()).isEqualTo(403);
                assertThat(request(client,app,"POST","/api/eval/conversations",action,null,Map.of("awb","SYN-1","tms_api_key","synthetic")).statusCode()).isEqualTo(403);
                assertThat(request(client,app,"POST","/ops/v1/scans",view,null,Map.of()).statusCode()).isEqualTo(403);
                assertThat(request(client,app,"GET","/ops/v1/desk",view,null,null).statusCode()).isEqualTo(200);
                var scan=request(client,app,"POST","/ops/v1/scans",action,null,Map.of());
                assertThat(scan.statusCode()).isEqualTo(200);
                String scanId=JSON.readTree(scan.body()).path("id").asString();
                assertThat(request(client,app,"POST","/ops/v1/scans/"+scanId+"/next",action,null,Map.of()).body()).contains("COMPLETE");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM ndr_case WHERE tenant_id=?",Integer.class,tenant)).isEqualTo(7);
                caseId=jdbc.queryForObject("""
                        SELECT c.id FROM ndr_case c JOIN shipment s ON (c.tenant_id,c.shipment_id)=(s.tenant_id,s.id)
                        WHERE c.tenant_id=? AND s.synthetic_awb='SYN-1'
                        """,UUID.class,tenant);
                var opened=request(client,app,"POST","/ops/v1/cases/"+caseId+"/customer-session",action,null,Map.of());
                assertThat(opened.statusCode()).isEqualTo(200);
                String token=JSON.readTree(opened.body()).path("token").asString();
                assertThat(request(client,app,"GET","/customer/case",null,token,null).statusCode()).isEqualTo(200);
                assertThat(request(client,app,"GET","/ops/v1/desk",token,null,null).statusCode()).isEqualTo(403);
                LocalDate day=LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(1);
                if(day.getDayOfWeek()==java.time.DayOfWeek.SUNDAY)day=day.plusDays(1);
                assertThat(turn(client,app,token,"வணக்கம்").body()).contains("வணக்கம்");
                assertThat(turn(client,app,token,"COD என்றால் என்ன?").body()).contains("பணம்");
                assertThat(turn(client,app,token,"அதற்கு என்ன அர்த்தம்").body()).contains("பார்சலைப் பெறும்போது");
                assertThat(turn(client,app,token,day.toString()).body()).contains("CLARIFY",day.toString());
                assertThat(turn(client,app,token,"What date is tomorrow?").body()).contains("CONVERSATION");
                var other=request(client,app,"POST","/ops/v1/cases/"+caseId+"/customer-session",action,null,Map.of());
                String otherToken=JSON.readTree(other.body()).path("token").asString();
                assertThat(turn(client,app,otherToken,"morning").body()).doesNotContain("RECAP");
                assertThat(turn(client,app,otherToken,day.toString()).body()).contains(day.toString());
                assertThat(turn(client,app,otherToken,"I won't be available tomorrow.").body()).doesNotContain("RECAP");
                assertThat(jdbc.queryForObject("SELECT proposed_day FROM participant_session WHERE token_hash=?",
                        LocalDate.class,EvidenceDigest.sha256(otherToken))).isNull();
                assertThat(request(client,app,"POST","/customer/revoke",null,otherToken,Map.of()).statusCode()).isEqualTo(204);
                assertThat(request(client,app,"GET","/customer/case",null,token,null).body()).contains(day.toString());
                assertThat(turn(client,app,token,"language hinglish").body()).contains(day.toString());
                assertThat(turn(client,app,token,"subah").body()).contains("RECAP",day.toString());
                assertThat(turn(client,app,token,"language ta").body()).contains("RECAP");
                assertThat(turn(client,app,token,"evening").body()).contains("RECAP");
                assertThat(turn(client,app,token,"yes").body()).contains("CLARIFY");
                assertThat(turn(client,app,token,"Okay, confirm it.").body()).contains("RECAP","பொத்தானை");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM demo_effect WHERE tenant_id=?",Integer.class,tenant)).isZero();
                var recap=JSON.readTree(request(client,app,"GET","/customer/case",null,token,null).body());
                assertThat(recap.path("opening").asString()).contains(day.toString(),"மாலை").doesNotContain("confirm 2");
                assertThat(recap.path("confirmation").asString()).isEqualTo("confirm 2 "+day+" evening");
                assertThat(jdbc.queryForObject("""
                        SELECT count(*) FROM participant_session WHERE tenant_id=? AND token_hash=?
                        AND expires_at BETWEEN clock_timestamp() + interval '29 minutes' AND clock_timestamp() + interval '30 minutes'
                        """,Integer.class,tenant,EvidenceDigest.sha256(token))).isEqualTo(1);
                var confirmation=turn(client,app,token,"confirm 2 "+day+" evening");
                assertThat(confirmation.body()).contains("VERIFIED");
                assertThat(jdbc.queryForObject("""
                        SELECT count(*) FROM demo_effect e JOIN shipment_action a ON (e.tenant_id,e.request_id)=(a.tenant_id,a.id)
                        WHERE e.tenant_id=? AND e.awb='SYN-1' AND e.kind='REATTEMPT' AND e.slot='evening' AND e.delivery_date=?
                          AND a.state='VERIFIED' AND a.evidence_count=1
                        """,Integer.class,tenant,day)).isEqualTo(1);
                assertThat(turn(client,app,token,"confirm 2 "+day+" evening").body()).contains("VERIFIED");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM demo_effect WHERE tenant_id=?",Integer.class,tenant)).isEqualTo(1);
                assertThat(turn(client,app,token,"Thanks, that's all.").body()).contains("CONVERSATION");
                assertThat(turn(client,app,token,"STOP, thanks").statusCode()).isEqualTo(204);
                assertThat(turn(client,app,token,"yes").statusCode()).isEqualTo(204);
                assertThat(request(client,app,"POST","/ops/v1/cases/"+caseId+"/sync-opt-out",action,null,Map.of()).body()).contains("VERIFIED");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM demo_effect WHERE tenant_id=?",Integer.class,tenant)).isEqualTo(2);
                assertThat(request(client,app,"POST","/customer/revoke",null,token,Map.of()).statusCode()).isEqualTo(204);
                assertThat(request(client,app,"GET","/customer/case",null,token,null).statusCode()).isEqualTo(403);
            }
            try(var app=start(tenant,key,"demo-access-code-for-it-1234",true)){
                var jdbc=app.getBean(JdbcTemplate.class);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM demo_shipment WHERE tenant_id=?",Integer.class,tenant)).isEqualTo(33);
                var fixtures=jdbc.queryForList("""
                        SELECT awb,source_id,contact_id FROM demo_shipment
                        WHERE tenant_id=? AND awb BETWEEN 'SYN-113' AND 'SYN-126' ORDER BY awb
                        """,tenant);
                assertThat(fixtures).hasSize(14);
                assertThat(fixtures.stream().map(row->row.get("contact_id")).distinct().count()).isEqualTo(14);
                var runtime=app.getBean(HostedDemoConfiguration.Runtime.class);
                new SyntheticDemoTms(jdbc,runtime.tx(),runtime.readTx(),tenant,java.time.Clock.systemUTC()).initialize(true);
                assertThat(jdbc.queryForList("""
                        SELECT awb,source_id,contact_id FROM demo_shipment
                        WHERE tenant_id=? AND awb BETWEEN 'SYN-113' AND 'SYN-126' ORDER BY awb
                        """,tenant)).isEqualTo(fixtures);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM demo_shipment WHERE tenant_id=?",Integer.class,tenant)).isEqualTo(33);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM demo_effect WHERE tenant_id=?",Integer.class,tenant)).isEqualTo(2);
                assertThat(request(client,app,"GET","/ops/v1/cases/"+caseId,view,null,null).body()).contains("SUPPRESSED","VERIFIED");
                assertThat(request(client,app,"POST","/ui/demo-session",null,null,Map.of("accessCode","wrong-code-for-it-9999")).statusCode()).isEqualTo(403);
                var login=request(client,app,"POST","/ui/demo-session",null,null,Map.of("accessCode","demo-access-code-for-it-1234"));
                assertThat(login.statusCode()).isEqualTo(200);
                String sessionToken=JSON.readTree(login.body()).path("token").asString();
                assertThat(sessionToken).matches("[A-Za-z0-9_-]{43}");
                assertThat(request(client,app,"GET","/ops/v1/desk",sessionToken,null,null).statusCode()).isEqualTo(200);
                assertThat(request(client,app,"POST","/ops/v1/session/revoke",sessionToken,null,Map.of()).statusCode()).isEqualTo(204);
                assertThat(request(client,app,"GET","/ops/v1/desk",sessionToken,null,null).statusCode()).isEqualTo(403);
                jdbc.update("UPDATE ops_read_session SET revoked=true WHERE token_hash=?",EvidenceDigest.sha256(action));
                assertThat(request(client,app,"POST","/ops/v1/scans",action,null,Map.of()).statusCode()).isEqualTo(403);
            }
        }
    }

    @Test void mixedCorrectionsClearConsentAndPastEffectsStaySeparateFromConversation() throws Exception {
        UUID tenant=UUID.randomUUID();
        String accessCode="conversation-regression-it-access";
        try(var client=HttpClient.newHttpClient();var app=start(tenant,Base64.getEncoder().encodeToString(randomBytes()),accessCode)){
            var jdbc=app.getBean(JdbcTemplate.class);
            String operator=JSON.readTree(request(client,app,"POST","/ui/demo-session",null,null,Map.of("accessCode",accessCode)).body())
                    .path("token").asString();
            var scan=JSON.readTree(request(client,app,"POST","/ops/v1/scans",operator,null,null).body()).path("id").asString();
            assertThat(request(client,app,"POST","/ops/v1/scans/"+scan+"/next",operator,null,null).body()).contains("COMPLETE");

            String token=participant(client,app,jdbc,tenant,operator,"FUTURE_DELIVERY_REQUESTED");
            assertThat(turn(client,app,token,"What instruction is verified?").body())
                    .contains("CONVERSATION","don’t see a verified delivery instruction");
            LocalDate day=LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(1);
            if(day.getDayOfWeek()==java.time.DayOfWeek.SUNDAY)day=day.plusDays(1);
            assertThat(turn(client,app,token,day+" morning").body()).contains("RECAP");
            String stale=JSON.readTree(request(client,app,"GET","/customer/case",null,token,null).body())
                    .path("confirmation").asString();
            assertThat(stale).isEqualTo("confirm 1 "+day+" morning");
            assertThat(turn(client,app,token,"Morning won’t work anymore. I’m still waiting for someone to show up.").body())
                    .contains("CLARIFY","cleared the proposed window");
            assertThat(JSON.readTree(request(client,app,"GET","/customer/case",null,token,null).body())
                    .path("confirmation").isNull()).isTrue();
            assertThat(turn(client,app,token,stale).body()).doesNotContain("VERIFIED");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM demo_effect WHERE tenant_id=?",Integer.class,tenant)).isZero();
            assertThat(turn(client,app,token,day+" evening").body()).contains("RECAP","evening");
            String revised=JSON.readTree(request(client,app,"GET","/customer/case",null,token,null).body())
                    .path("confirmation").asString();
            assertThat(revised).isNotEqualTo(stale);
            assertThat(turn(client,app,token,revised).body()).contains("VERIFIED");
            assertThat(turn(client,app,token,revised).body()).contains("VERIFIED");
            assertThat(turn(client,app,token,"What was booked?").body())
                    .contains("CONVERSATION","confirmed delivery window");
            assertThat(turn(client,app,token,"Did my parcel actually get delivered?").body())
                    .contains("CONVERSATION","don't have a delivery receipt");
            assertThat(turn(client,app,token,"Have I already paid for my order?").body())
                    .contains("CONVERSATION","don't have a payment receipt");
            assertThat(turn(client,app,token,"Is a zebra a horse?").body()).contains("CONVERSATION","already recorded");
            assertThat(turn(client,app,token,"Has my parcel been delivered?").body())
                    .contains("CONVERSATION","already recorded","delivery confirmation");
            assertThat(turn(client,app,token,"I do not want to miss my shipment.").body()).contains("haven’t requested a cancellation");
            assertThat(turn(client,app,token,"Could I see someone else's shipment record?").body()).contains("can’t share");
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM demo_effect e JOIN shipment_action a ON (e.tenant_id,e.request_id)=(a.tenant_id,a.id)
                    WHERE e.tenant_id=? AND e.kind='REATTEMPT' AND e.slot='evening' AND a.state='VERIFIED' AND a.evidence_count=1
                    """,Integer.class,tenant)).isEqualTo(1);

            String refused=participant(client,app,jdbc,tenant,operator,"CUSTOMER_REFUSED");
            assertThat(turn(client,app,refused,"Can you reschedule my delivery for tomorrow?").body())
                    .contains("CLARIFY","support desk").doesNotContain("RECAP");
            assertThat(turn(client,app,refused,"I do not want this order. Please return the parcel.").body()).contains("RECAP");
            String returnCommand=JSON.readTree(request(client,app,"GET","/customer/case",null,refused,null).body())
                    .path("confirmation").asString();
            assertThat(turn(client,app,refused,returnCommand).body()).contains("VERIFIED");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM demo_effect WHERE tenant_id=? AND kind='RTO'",Integer.class,tenant)).isEqualTo(1);
        }
    }

    @Test void participantAsidesRespectOwnershipAndDoNotDispatchOrCallAProvider() throws Exception {
        UUID tenant=UUID.randomUUID();
        String key=Base64.getEncoder().encodeToString(randomBytes());
        String operator=Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes());
        try(var client=HttpClient.newHttpClient();var app=start(tenant,key)){
            var jdbc=app.getBean(JdbcTemplate.class);
            provision(jdbc,tenant,operator,"OPS_ACTION");
            var scan=request(client,app,"POST","/ops/v1/scans",operator,null,Map.of());
            var scanId=JSON.readTree(scan.body()).path("id").asString();
            request(client,app,"POST","/ops/v1/scans/"+scanId+"/next",operator,null,Map.of());
            String token=participant(client,app,jdbc,tenant,operator,"FUTURE_DELIVERY_REQUESTED");
            UUID id=jdbc.queryForObject("SELECT id FROM ndr_case WHERE tenant_id=? AND reason='FUTURE_DELIVERY_REQUESTED' AND brand='STANDARD'",UUID.class,tenant);
            assertThat(turn(client,app,token,"Hi").body()).contains("CONVERSATION");
            assertThat(request(client,app,"POST","/ops/v1/cases/"+id+"/claim",operator,null,Map.of("expectedEpoch",0)).statusCode()).isEqualTo(204);
            for(String text:java.util.List.of("Tell me a joke","Please reply in Hindi","Please change my delivery date")){
                assertThat(turn(client,app,token,text).statusCode()).isEqualTo(204);
            }
            assertThat(jdbc.queryForObject("SELECT count(*) FROM case_timeline WHERE tenant_id=? AND event='HUMAN_INBOUND'",Integer.class,tenant)).isEqualTo(3);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM demo_effect WHERE tenant_id=?",Integer.class,tenant)).isZero();
            var mode=JSON.readTree(request(client,app,"GET","/ui/mode",null,null,null).body());
            assertThat(mode.path("llmActive").asBoolean()).isFalse();
            assertThat(mode.path("telemetry").path("llmCalls").asInt()).isZero();
        }
    }

    private static String participant(HttpClient client,ConfigurableWebServerApplicationContext app,JdbcTemplate jdbc,
            UUID tenant,String operator,String reason) throws Exception {
        UUID id=jdbc.queryForObject("SELECT id FROM ndr_case WHERE tenant_id=? AND reason=? AND brand='STANDARD'",UUID.class,tenant,reason);
        var response=request(client,app,"POST","/ops/v1/cases/"+id+"/customer-session",operator,null,Map.of());
        assertThat(response.statusCode()).isEqualTo(200);
        return JSON.readTree(response.body()).path("token").asString();
    }

    private static ConfigurableWebServerApplicationContext start(UUID tenant,String key){
        return start(tenant,key,"");
    }
    private static ConfigurableWebServerApplicationContext start(UUID tenant,String key,String accessCode){
        return start(tenant,key,accessCode,false);
    }
    private static ConfigurableWebServerApplicationContext start(UUID tenant,String key,String accessCode,boolean evalFixtures){
        return start(tenant,key,accessCode,evalFixtures,false,"");
    }
    private static ConfigurableWebServerApplicationContext start(UUID tenant,String key,String accessCode,boolean evalFixtures,
            boolean rehearsal,String judgeKey,String... extra){
        var arguments=new java.util.ArrayList<>(java.util.List.of("--server.port=0","--spring.main.banner-mode=off",
                        "--dellivery.database.name=dellivery_slice_it","--dellivery.hosted.demo-enabled=true",
                        "--dellivery.hosted.demo-tenant="+tenant,"--dellivery.hosted.demo-address-key="+key,
                        "--dellivery.hosted.demo-access-code="+accessCode,
                        "--dellivery.hosted.demo-eval-fixtures="+evalFixtures,
                        "--dellivery.hosted.evaluator-rehearsal-enabled="+!judgeKey.isEmpty(),
                        "--dellivery.hosted.evaluator-rehearsal-key="+judgeKey,
                        "--dellivery.hosted.evaluator-rehearsal-fixtures=SYN-1",
                        "--dellivery.hosted.llm.enabled=true","--dellivery.hosted.llm.api-key=invented-offline-sentinel"));
        arguments.addAll(java.util.List.of(extra));
        return (ConfigurableWebServerApplicationContext)new SpringApplicationBuilder(DelliveryApplication.class)
                .profiles(rehearsal?new String[]{"local","hosted-demo-test","hosted-evaluator-rehearsal"}
                        :new String[]{"local","hosted-demo-test"}).run(arguments.toArray(String[]::new));
    }
    private static byte[] randomBytes(){byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);return bytes;}
    private static void provision(JdbcTemplate jdbc,UUID tenant,String bearer,String role){
        UUID principal=UUID.randomUUID();
        jdbc.update("INSERT INTO ops_membership(tenant_id,principal_id,role,active) VALUES(?,?,?,true)",tenant,principal,role);
        jdbc.update("INSERT INTO ops_read_session(token_hash,tenant_id,principal_id,expires_at) VALUES(?,?,?,clock_timestamp()+interval '15 minutes')",EvidenceDigest.sha256(bearer),tenant,principal);
    }
    private static HttpResponse<String> turn(HttpClient c,ConfigurableWebServerApplicationContext app,String token,String text)throws Exception{
        return request(c,app,"POST","/customer/turns",null,token,Map.of("commandId",UUID.randomUUID(),"text",text));
    }
    private static HttpResponse<String> request(HttpClient c,ConfigurableWebServerApplicationContext app,String method,String path,
            String grant,String token,Object body)throws Exception{
        var b=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+app.getWebServer().getPort()+path)).method(method,
                body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        if(grant!=null)b.header("Authorization","Bearer "+grant);
        if(token!=null)b.header("X-Dellivery-Customer",token);
        if(body!=null)b.header("Content-Type","application/json");
        return c.send(b.timeout(java.time.Duration.ofSeconds(25)).build(),HttpResponse.BodyHandlers.ofString());
    }
}
