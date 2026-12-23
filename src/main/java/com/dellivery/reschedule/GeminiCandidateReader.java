package com.dellivery.reschedule;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.json.JsonMapper;

/** Candidate-only integration for an explicitly authorized synthetic benchmark. */
final class GeminiCandidateReader implements CandidateReader,AutoCloseable {
    record Settings(boolean enabled,boolean zeroSpendVerified,String model,String key,int maximumRequests) {
        Settings {
            if(enabled&&(!zeroSpendVerified||model==null||!model.matches("gemini-[a-z0-9.-]{3,60}")
                    ||key==null||key.isBlank()||maximumRequests<1||maximumRequests>24))
                throw new IllegalArgumentException("Provider benchmark gate not satisfied");
        }
        @Override public String toString(){return "Gemini benchmark settings (credential protected)";}
    }
    private final Settings settings;
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final JsonMapper mapper=JsonMapper.builder().build();
    private final java.util.concurrent.atomic.AtomicInteger admissions=new java.util.concurrent.atomic.AtomicInteger();
    GeminiCandidateReader(Settings settings){this.settings=settings;}

    @Override public Observation read(Projection projection) {
        long start=System.nanoTime();
        if(!settings.enabled()||projection==null||admissions.incrementAndGet()>settings.maximumRequests())
            return new Observation("DISABLED_OR_BUDGET",null,null,null,0);
        try {
            String prompt="Scheduling candidate schema v1. Preserve only the projected day/window. Clarify when ambiguous. No tools or actions. "+
                    mapper.writeValueAsString(projection);
            var enumDay=Map.of("type","string","enum",List.of("TODAY","TOMORROW","UNKNOWN"));
            var enumWindow=Map.of("type","string","enum",List.of("MORNING","AFTERNOON","EVENING","UNKNOWN"));
            var schema=Map.of("type","object","properties",Map.of("day",enumDay,"window",enumWindow,"clarify",Map.of("type","boolean")),
                    "required",List.of("day","window","clarify"),"additionalProperties",false);
            var body=Map.of("contents",List.of(Map.of("parts",List.of(Map.of("text",prompt)))),
                    "generationConfig",Map.of("temperature",0,"candidateCount",1,"maxOutputTokens",128,
                            "responseMimeType","application/json","responseJsonSchema",schema));
            var request=HttpRequest.newBuilder(URI.create("https://generativelanguage.googleapis.com/v1beta/models/"+
                    settings.model()+":generateContent")).timeout(Duration.ofSeconds(6))
                    .header("x-goog-api-key",settings.key()).header("Content-Type","application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body))).build();
            var pending=client.sendAsync(request,ignored->new HttpTms.BoundedBody());
            HttpResponse<byte[]> response;
            try {response=pending.get(6,TimeUnit.SECONDS);}
            catch(Exception failed){pending.cancel(true);if(failed instanceof InterruptedException)Thread.currentThread().interrupt();return failed(start,"TIMEOUT_OR_TRANSPORT");}
            if(response.statusCode()!=200)return failed(start,"HTTP_"+response.statusCode());
            var root=mapper.readTree(response.body());
            String candidate=root.path("candidates").path(0).path("content").path("parts").path(0).path("text").asString("");
            var usage=root.path("usageMetadata");
            var valid=CandidateReader.validate(projection,candidate);
            return new Observation(valid==null?"SCHEMA_OR_SEMANTIC_FAILURE":"CANDIDATE",valid,
                    usage.path("promptTokenCount").isNumber()?usage.path("promptTokenCount").asLong():null,
                    usage.path("candidatesTokenCount").isNumber()?usage.path("candidatesTokenCount").asLong():null,
                    (System.nanoTime()-start)/1_000_000);
        } catch(RuntimeException failure){return failed(start,"INVALID_RESPONSE");}
    }
    private static Observation failed(long start,String reason){return new Observation(reason,null,null,null,(System.nanoTime()-start)/1_000_000);}
    @Override public void close(){client.close();}
}
