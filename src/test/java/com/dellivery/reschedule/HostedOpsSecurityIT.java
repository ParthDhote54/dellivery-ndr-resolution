package com.dellivery.reschedule;

import com.dellivery.DelliveryApplication;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.ConfigurableWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.assertThat;

class HostedOpsSecurityIT {
    private static final String DESK="/ops/v1/desk";

    @Test void scopedReadAccessRejectsMissingExpiredRevokedAndWrongRoleGrants() throws Exception {
        assertThat(System.getenv("DELLIVERY_DB_NAME")).isEqualTo("dellivery_it");
        try(var context=(ConfigurableWebServerApplicationContext)new SpringApplicationBuilder(DelliveryApplication.class)
                .profiles("local","hosted-security-test").run("--server.port=0","--dellivery.database.name=dellivery_slice_it",
                        "--dellivery.hosted.ops-enabled=true","--spring.main.banner-mode=off");var client=HttpClient.newHttpClient()) {
            var jdbc=context.getBean(JdbcTemplate.class);
            UUID a=UUID.randomUUID(),b=UUID.randomUUID();
            UUID caseA=seed(jdbc,a),caseB=seed(jdbc,b);
            var valid=grant(jdbc,a,"OPS_VIEW",true,false,false);
            var second=grant(jdbc,b,"OPS_VIEW",true,false,false);
            for(String credential:new String[]{null,"bad",randomToken(),grant(jdbc,a,"OPS_ACTION",true,false,false),
                    grant(jdbc,a,"OPS_VIEW",false,false,false),grant(jdbc,a,"OPS_VIEW",true,true,false),
                    grant(jdbc,a,"OPS_VIEW",true,false,true)}) {
                var denied=request(client,context,"GET",DESK,credential);
                assertThat(denied.statusCode()).isEqualTo(403);
                assertThat(denied.body()).doesNotContain(caseA.toString(),caseB.toString());
            }
            var first=request(client,context,"GET",DESK,valid);
            assertThat(first.statusCode()).isEqualTo(200);
            assertThat(first.body()).contains(caseA.toString()).doesNotContain(caseB.toString(),"SYN-123",valid);
            assertThat(first.headers().firstValue("Cache-Control")).hasValue("no-store");
            assertThat(request(client,context,"GET",DESK,second).body()).contains(caseB.toString()).doesNotContain(caseA.toString());
            assertThat(request(client,context,"GET",DESK+"?search="+caseB,valid).body()).doesNotContain(caseB.toString());
            assertThat(request(client,context,"POST",DESK,valid).statusCode()).isEqualTo(403);
            assertThat(request(client,context,"GET","/local/desk",valid).statusCode()).isEqualTo(403);
            assertThat(request(client,context,"POST","/api/eval/conversations",valid).statusCode()).isEqualTo(403);
            jdbc.update("UPDATE ops_read_session SET revoked=true WHERE token_hash=?",EvidenceDigest.sha256(valid));
            assertThat(request(client,context,"GET",DESK,valid).statusCode()).isEqualTo(403);
        }
    }

    private static UUID seed(JdbcTemplate jdbc,UUID tenant){
        UUID shipment=UUID.randomUUID(),caseId=UUID.randomUUID();
        jdbc.update("INSERT INTO tenant(id) VALUES (?)",tenant);
        jdbc.update("INSERT INTO shipment(tenant_id,id,synthetic_awb) VALUES (?,?,'SYN-123')",tenant,shipment);
        jdbc.update("""
                INSERT INTO ndr_case(tenant_id,id,shipment_id,source_id,failed_attempt,reason,observed_at,brand,language,target_verified)
                VALUES (?,?,?,?,1,'CUSTOMER_NOT_REACHABLE',clock_timestamp(),'STANDARD','EN',true)
                """,tenant,caseId,shipment,UUID.randomUUID());
        return caseId;
    }

    private static String grant(JdbcTemplate jdbc,UUID tenant,String role,boolean active,boolean expired,boolean revoked){
        UUID principal=UUID.randomUUID();String token=randomToken();
        jdbc.update("INSERT INTO ops_membership(tenant_id,principal_id,role,active) VALUES (?,?,?,?)",tenant,principal,role,active);
        jdbc.update("""
                INSERT INTO ops_read_session(token_hash,tenant_id,principal_id,issued_at,expires_at,revoked)
                VALUES (?,?,?,clock_timestamp()-interval '2 minutes',clock_timestamp()+ (? * interval '1 minute'),?)
                """,EvidenceDigest.sha256(token),tenant,principal,expired?-1:15,revoked);
        return token;
    }

    private static String randomToken(){byte[] b=new byte[32];new SecureRandom().nextBytes(b);return Base64.getUrlEncoder().withoutPadding().encodeToString(b);}

    private static HttpResponse<String> request(HttpClient client,ConfigurableWebServerApplicationContext context,String method,String path,String token) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+context.getWebServer().getPort()+path))
                .timeout(Duration.ofSeconds(8)).method(method,HttpRequest.BodyPublishers.noBody());
        if(token!=null)builder.header("Authorization","Bearer "+token);
        return client.send(builder.build(),HttpResponse.BodyHandlers.ofString());
    }
}
