package com.dellivery.reschedule;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

import tools.jackson.databind.json.JsonMapper;

final class HttpTms implements TmsPort, AutoCloseable {
    private static final int MAX_RESPONSE = 131_072;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER).version(HttpClient.Version.HTTP_1_1).build();
    private final JsonMapper json = JsonMapper.builder().build();
    private final URI base;
    private final String bearer;
    private final Clock clock;

    HttpTms(URI base, String bearer, Clock clock) {
        if (!"http".equals(base.getScheme()) || !"127.0.0.1".equals(base.getHost())
                || base.getPort() < 1 || base.getRawUserInfo() != null
                || base.getRawQuery() != null || base.getRawFragment() != null
                || !(base.getPath().isEmpty() || base.getPath().equals("/"))) {
            throw new IllegalArgumentException("Controlled TMS must use a loopback origin");
        }
        if (bearer == null || !bearer.matches("[a-zA-Z0-9_-]{24,128}")) {
            throw new IllegalArgumentException("Invalid controlled TMS credential");
        }
        this.base = base;
        this.bearer = bearer;
        this.clock = clock;
    }

    @Override
    public Page page(int page, String awb) {
        String filter = awb == null ? "" : "&awb=" + checkedAwb(awb);
        return parse(exchange(request("/v1/ndr?status=open&page=" + page + "&per_page=50" + filter).GET()), Page.class);
    }

    @Override
    public Snapshot shipment(String awb) {
        return parse(exchange(request("/v1/shipments/" + checkedAwb(awb)).GET()), Snapshot.class);
    }

    @Override
    public Serviceability serviceability(String pincode) {
        if (pincode == null || !pincode.matches("[0-9]{6}")) {
            throw new Failure(Fault.MALFORMED, Duration.ZERO);
        }
        return parse(exchange(request("/v1/pincodes/" + pincode).GET()), Serviceability.class);
    }

    @Override
    public void mutate(String awb, UUID key, ActionChoice.Kind kind, String canonicalBody) {
        exchange(request("/v1/shipments/" + checkedAwb(awb) + "/" + kind.path)
                .header("Idempotency-Key", key.toString()).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(canonicalBody)));
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(5))
                .header("Accept", "application/json").header("Authorization", "Bearer " + bearer);
    }

    private byte[] exchange(HttpRequest.Builder request) {
        var pending = client.sendAsync(request.build(), ignored -> new BoundedBody());
        HttpResponse<byte[]> response;
        try {
            response = pending.get(5, TimeUnit.SECONDS);
        } catch (InterruptedException interruption) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new Failure(Fault.UNAVAILABLE, Duration.ZERO);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException unavailable) {
            pending.cancel(true);
            throw new Failure(Fault.UNAVAILABLE, Duration.ZERO);
        }
        int status = response.statusCode();
        if (status == 429) {
            throw new Failure(Fault.THROTTLED, retryAfter(response.headers().firstValue("Retry-After").orElse("")));
        }
        if (status < 200 || status >= 300) {
            throw new Failure(status >= 500 ? Fault.UNAVAILABLE : Fault.REJECTED, Duration.ZERO);
        }
        return response.body();
    }

    private Duration retryAfter(String header) {
        try {
            Duration parsed = header.matches("[0-9]{1,9}") ? Duration.ofSeconds(Long.parseLong(header))
                    : Duration.between(clock.instant(), ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
            return parsed.isNegative() || parsed.isZero() ? Duration.ofMinutes(1) : parsed;
        } catch (RuntimeException unusableHeader) {
            return Duration.ofMinutes(1);
        }
    }

    private <T> T parse(byte[] body, Class<T> type) {
        try {
            T value = json.readValue(body, type);
            if (value != null) {
                return value;
            }
        } catch (tools.jackson.core.JacksonException invalidJson) {
            // Provider payloads may contain identifiers and must not escape through diagnostics.
        }
        throw new Failure(Fault.MALFORMED, Duration.ZERO);
    }

    private static String checkedAwb(String awb) {
        if (awb == null || !awb.matches("SYN-[0-9]{1,20}")) {
            throw new Failure(Fault.MALFORMED, Duration.ZERO);
        }
        return awb;
    }

    @Override
    public void close() {
        client.close();
    }

    static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private Flow.Subscription subscription;

        public CompletionStage<byte[]> getBody() { return result; }
        public void onSubscribe(Flow.Subscription incoming) {
            subscription = incoming;
            incoming.request(1);
        }
        public void onNext(List<ByteBuffer> buffers) {
            for (var buffer : buffers) {
                if (buffer.remaining() > MAX_RESPONSE - bytes.size()) {
                    subscription.cancel();
                    result.completeExceptionally(new IllegalStateException("Response exceeds limit"));
                    return;
                }
                byte[] chunk = new byte[buffer.remaining()];
                buffer.get(chunk);
                bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }
        public void onError(Throwable error) { result.completeExceptionally(error); }
        public void onComplete() { result.complete(bytes.toByteArray()); }
    }
}
