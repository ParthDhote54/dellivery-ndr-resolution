package com.dellivery.reschedule;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Explicit sandbox contract probe, separate from the controlled mutation transport.
 * Never exposes raw customer/address/item payloads or accepts a configurable origin.
 */
final class OfficialSandboxReads implements AutoCloseable {
    private static final URI BASE=URI.create("https://d2fx6o52qv8n2b.cloudfront.net");
    record Seed(String ndrId,String awb,int attempt,String reason,String pin) {
        @Override public String toString(){return "Scoped seed reference (protected)";}
    }
    record Feed(int page,int perPage,int total,Integer nextPage,List<Seed> seeds) {}
    record Target(String shape,int total,List<Seed> seeds,boolean complete) {}
    record Shipment(String status,int timelineCount,boolean hasRequestCorrelation, List<String> timelineFields) {}
    record Pin(boolean valid,boolean serviceable) {}
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build();
    private final JsonMapper json=JsonMapper.builder().build();
    private final String key;
    OfficialSandboxReads(String key) {
        if(key==null||key.isBlank()||key.length()>512||key.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Isolated sandbox credential missing or invalid");
        this.key=key;
    }
    Feed firstSmallPage() {
        return page(1,2);
    }
    Feed page(int page,int size) {
        if(page<1||page>1000||size<1||size>50)throw malformed();
        return feed(get("/v1/ndr?status=open&page="+page+"&per_page="+size),page,size);
    }
    Target target(Seed seed) {
        if(seed==null||!seed.awb().matches("[A-Za-z0-9_-]{1,80}"))throw malformed();
        var root=get("/v1/ndr?status=open&page=1&per_page=50&awb="+seed.awb());
        String shape;
        var seeds=new ArrayList<Seed>();
        if(root.isObject()&&root.has("ndr_id")&&root.has("awb")){
            shape="DIRECT_NDR";seeds.add(seed(root));
        }else if(root.path("data").isObject()){
            shape="DATA_OBJECT";seeds.add(seed(root.path("data")));
        }else if(root.path("data").isArray()||root.isArray()){
            shape=root.isArray()?"DIRECT_ARRAY":"DATA_ARRAY";
            var data=root.isArray()?root:root.path("data");
            if(data.size()>50)throw malformed();
            for(var item:data)seeds.add(seed(item));
        }else throw malformed();
        boolean complete=(!root.has("next_page")||root.path("next_page").isNull())
                &&(!root.has("total")||root.path("total").isIntegralNumber()&&root.path("total").asInt()==seeds.size());
        if(seeds.stream().anyMatch(s->!s.awb().equals(seed.awb())))throw malformed();
        return new Target(shape,root.has("total")?root.path("total").asInt(-1):seeds.size(),List.copyOf(seeds),complete);
    }
    private Feed feed(JsonNode root,int page,int size) {
        if(!root.path("data").isArray()||root.path("data").size()>size
                ||root.path("page").asInt(-1)!=page||root.path("per_page").asInt(-1)!=size
                ||!root.path("total").isIntegralNumber()||root.path("total").asInt(-1)<0)throw malformed();
        var seeds=new ArrayList<Seed>();
        for(JsonNode row:root.path("data"))seeds.add(seed(row));
        JsonNode next=root.path("next_page");
        if(!next.isNull()&&(!next.isIntegralNumber()||next.asInt()!=page+1))throw malformed();
        return new Feed(page,size,root.path("total").asInt(),next.isNull()?null:next.asInt(),List.copyOf(seeds));
    }
    private Seed seed(JsonNode row){
        String awb=row.path("awb").asString("");
        String ndr=row.path("ndr_id").asString("");
        String reason=row.path("reason_code").asString("");
        int attempt=row.path("attempt_no").asInt(-1);
        if(!ndr.matches("[A-Za-z0-9_-]{1,120}")||!awb.matches("[A-Za-z0-9_-]{1,80}")
                ||!reason.matches("[A-Z_]{1,64}")||attempt<1)throw malformed();
        String pin=row.path("address").path("pincode").asString("");
        return new Seed(ndr,awb,attempt,reason,pin.matches("[0-9]{6}")?pin:null);
    }
    Shipment shipment(Seed seed) {
        if(seed==null||!seed.awb().matches("[A-Za-z0-9_-]{1,80}"))throw malformed();
        return shipmentResponse(seed.awb(),get("/v1/shipments/"+seed.awb()));
    }
    static Shipment shipmentResponse(String expectedAwb,JsonNode root) {
        String status=root.path("status").asString("");
        if(!expectedAwb.equals(root.path("awb").asString())||!status.matches("[A-Za-z_ -]{1,45}")
                ||!root.path("timeline").isArray())throw malformed();
        boolean correlation=false;
        var fields=new java.util.TreeSet<String>();
        for(var event:root.path("timeline")){
            // Presence is only a structural observation. It does not prove mutation attribution.
            if(!event.isObject())throw malformed();
            for(String field:List.of("at","event","detail","idempotency_key","request_id","action_id","idempotencyKey","requestId"))
                if(event.has(field))fields.add(field);
            for(String field:List.of("idempotency_key","request_id","action_id","idempotencyKey","requestId"))
                if(event.has(field)||event.path("detail").has(field))correlation=true;
        }
        // Record only expected public schema keys; never echo an attacker-supplied key name.
        return new Shipment(status,root.path("timeline").size(),correlation,List.copyOf(fields));
    }
    Pin pin(String pin) {
        if(pin==null||!pin.matches("[0-9]{6}"))throw malformed();
        return pinResponse(pin,get("/v1/pincodes/"+pin));
    }
    static Pin pinResponse(String pin,JsonNode root) {
        if(!pin.equals(root.path("pincode").asString())||!root.path("valid").isBoolean()||!root.path("serviceable").isBoolean())
            throw malformed();
        return new Pin(root.path("valid").asBoolean(),root.path("serviceable").asBoolean());
    }
    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(BASE.resolve(path)).timeout(Duration.ofSeconds(6))
                .header("Authorization","Bearer "+key).header("Accept","application/json");
    }

    /**
     * Offline request preparation for documented routes. This class only sends GETs.
     * The caller must eventually supply the already-persisted intent ID and choice.
     */
    HttpRequest prepareMutation(String awb,UUID intent,ActionChoice choice) {
        if(awb==null||!awb.matches("[A-Za-z0-9_-]{1,80}")||intent==null||choice==null)throw malformed();
        return request("/v1/shipments/"+awb+"/"+choice.kind().path)
                .header("Content-Type","application/json")
                .header("Idempotency-Key",intent.toString())
                .POST(HttpRequest.BodyPublishers.ofString(choice.body())).build();
    }

    private JsonNode get(String path) {
        var request=request(path).GET().build();
        var pending=client.sendAsync(request,ignored->new HttpTms.BoundedBody());
        HttpResponse<byte[]> response;
        try{response=pending.get(6,TimeUnit.SECONDS);}
        catch(Exception failure){pending.cancel(true);if(failure instanceof InterruptedException)Thread.currentThread().interrupt();
            throw new TmsPort.Failure(TmsPort.Fault.UNAVAILABLE,Duration.ZERO);}
        if(response.statusCode()==429){
            String value=response.headers().firstValue("Retry-After").orElse("");
            Duration delay;
            try{delay=value.matches("[0-9]{1,9}")?Duration.ofSeconds(Long.parseLong(value)):
                    Duration.between(java.time.Instant.now(),ZonedDateTime.parse(value,DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());}
            catch(RuntimeException invalid){delay=Duration.ofMinutes(1);}
            throw new TmsPort.Failure(TmsPort.Fault.THROTTLED,delay.isNegative()||delay.isZero()?Duration.ofMinutes(1):delay);
        }
        if(response.statusCode()!=200)throw new TmsPort.Failure(response.statusCode()>=500?TmsPort.Fault.UNAVAILABLE:TmsPort.Fault.REJECTED,Duration.ZERO);
        try{return json.readTree(response.body());}
        catch(RuntimeException invalid){throw malformed();}
    }
    private static TmsPort.Failure malformed(){return new TmsPort.Failure(TmsPort.Fault.MALFORMED,Duration.ZERO);}
    @Override public void close(){client.close();}
}
