package com.dellivery.reschedule;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OfficialRequestContractTest {
    @Test
    void reportedReadSchemaCannotAttributeAGenericTimestampedEvent() {
        var json=JsonMapper.builder().build();
        var timeline=json.readTree("""
                {"awb":"fixture-123","status":"NDR",
                 "timeline":[{"at":"2026-12-27T00:00:00Z","event":"fixture_event","detail":{"slot":"evening"}}]}
                """);
        var observed=OfficialSandboxReads.shipmentResponse("fixture-123",timeline);
        assertThat(observed.status()).isEqualTo("NDR");
        assertThat(observed.timelineCount()).isEqualTo(1);
        assertThat(observed.timelineFields()).containsExactly("at","detail","event");
        assertThat(observed.hasRequestCorrelation()).isFalse();
        assertThatThrownBy(()->OfficialSandboxReads.shipmentResponse("fixture-124",timeline))
                .isInstanceOf(TmsPort.Failure.class);
        var pin=json.readTree("""
                {"pincode":"012345","valid":true,"serviceable":false}
                """);
        assertThat(OfficialSandboxReads.pinResponse("012345",pin)).isEqualTo(new OfficialSandboxReads.Pin(true,false));
        assertThatThrownBy(()->OfficialSandboxReads.pinResponse("654321",pin)).isInstanceOf(TmsPort.Failure.class);
    }

    @Test
    void preparesDocumentedWireRequestsWithoutSendingThem() throws Exception {
        try(var sandbox=new OfficialSandboxReads("invented-wire-contract-key")){
            var intent=UUID.randomUUID();
            assertRequest(sandbox.prepareMutation("fixture-123",intent,ActionChoice.scheduling(
                    new SchedulingPolicy.Choice(LocalDate.parse("2026-12-28"),SchedulingPolicy.Slot.EVENING))),
                    "reattempt",intent,"""
                    {"date":"2026-12-28","slot":"evening","note":"Confirmed delivery window"}
                    """);
            assertRequest(sandbox.prepareMutation("fixture-123",intent,ActionChoice.address(
                    new ActionChoice.Address("Synthetic Lane","Test Marker","Invented City","012345"))),
                    "address",intent,"""
                    {"line1":"Synthetic Lane","landmark":"Test Marker","city":"Invented City","pincode":"012345"}
                    """);
            assertRequest(sandbox.prepareMutation("fixture-123",intent,ActionChoice.simple(ActionChoice.Kind.PREPAID)),
                    "payment-mode",intent,"""
                    {"mode":"prepaid"}
                    """);
            assertRequest(sandbox.prepareMutation("fixture-123",intent,ActionChoice.simple(ActionChoice.Kind.RTO)),
                    "rto",intent,"""
                    {"reason":"CUSTOMER_REFUSED"}
                    """);
            var stop=ActionChoice.simple(ActionChoice.Kind.OPT_OUT);
            assertRequest(sandbox.prepareMutation("fixture-123",intent,stop),"opt-out",intent,"{}");
            assertThatThrownBy(()->sandbox.prepareMutation("../another-path",intent,stop)).isInstanceOf(TmsPort.Failure.class);
            assertThatThrownBy(()->sandbox.prepareMutation("fixture-123",null,stop)).isInstanceOf(TmsPort.Failure.class);
        }
    }

    private static void assertRequest(HttpRequest request,String route,UUID intent,String expected) throws Exception {
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.uri().toString()).isEqualTo("https://d2fx6o52qv8n2b.cloudfront.net/v1/shipments/fixture-123/"+route);
        assertThat(request.headers().firstValue("Authorization")).contains("Bearer invented-wire-contract-key");
        assertThat(request.headers().firstValue("Idempotency-Key")).contains(intent.toString());
        assertThat(request.headers().firstValue("Content-Type")).contains("application/json");
        var collected=new CompletableFuture<String>();
        var bytes=new ByteArrayOutputStream();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
            public void onSubscribe(Flow.Subscription subscription){subscription.request(Long.MAX_VALUE);}
            public void onNext(ByteBuffer buffer){byte[] part=new byte[buffer.remaining()];buffer.get(part);bytes.writeBytes(part);}
            public void onError(Throwable failure){collected.completeExceptionally(failure);}
            public void onComplete(){collected.complete(bytes.toString(StandardCharsets.UTF_8));}
        });
        var json=JsonMapper.builder().build();
        assertThat(json.readTree(collected.get(1,TimeUnit.SECONDS))).isEqualTo(json.readTree(expected));
    }
}
