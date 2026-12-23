package com.dellivery.reschedule;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;

final class ScriptedTms implements AutoCloseable {
    enum WriteFault { NONE, COMMIT_AND_DROP, DROP_BEFORE_COMMIT, COMMIT_HIDE_HISTORY }

    private record Request(String date, String slot, String note) {}
    private record Accepted(String awb, String body, String kind) {}

    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpServer http;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final String key = UUID.randomUUID().toString();
    private final List<TmsPort.Ndr> ndrs = new CopyOnWriteArrayList<>();
    private final ConcurrentHashMap<String, List<TmsPort.Effect>> effects = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Accepted> requests = new ConcurrentHashMap<>();
    final AtomicInteger posts = new AtomicInteger();
    final AtomicInteger reads = new AtomicInteger();
    final AtomicInteger failedReads = new AtomicInteger();
    final List<Long> wireStarts = new CopyOnWriteArrayList<>();
    volatile boolean throttled;
    volatile boolean repeatPage;
    volatile boolean hideHistory;
    volatile LocalDate unattributedDate;
    volatile String unattributedSlot;
    volatile String status = "OPEN";
    volatile WriteFault fault = WriteFault.NONE;
    volatile Runnable beforeShipment = () -> {};
    volatile Runnable atPost = () -> {};
    volatile int activeAttempt = 1;
    volatile boolean serviceable = true;
    volatile boolean malformedPin;

    ScriptedTms(int size) throws IOException {
        for (int i = 1; i <= size; i++) {
            add("SYN-" + i, 1, new UUID(0, i));
        }
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.setExecutor(executor);
        http.createContext("/v1/", this::handle);
        http.start();
    }

    void add(String awb, int attempt, UUID contact) {
        add(awb,attempt,contact,"CUSTOMER_NOT_REACHABLE","STANDARD","EN");
    }
    void add(String awb,int attempt,UUID contact,String reason,String brand,String language) {
        add(awb,attempt,contact,reason,brand,language,null);
    }
    void add(String awb,int attempt,UUID contact,String reason,String brand,String language,String sourceCity) {
        ndrs.add(new TmsPort.Ndr(UUID.nameUUIDFromBytes((awb + "#" + attempt).getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                awb, contact, attempt, reason, Instant.parse("2026-12-22T02:00:00Z"),brand,language,sourceCity));
    }

    URI origin() { return URI.create("http://127.0.0.1:" + http.getAddress().getPort()); }
    String key() { return key; }

    List<TmsPort.Effect> independentHistory(String awb) {
        return List.copyOf(effects.getOrDefault(awb, List.of()));
    }

    String independentBody(UUID request) {
        return requests.get(request).body();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!("Bearer " + key).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                exchange.sendResponseHeaders(401, -1);
                return;
            }
            wireStarts.add(System.nanoTime());
            String path = exchange.getRequestURI().getPath();
            if ("GET".equals(exchange.getRequestMethod())) {
                reads.incrementAndGet();
                if (throttled) {
                    exchange.getResponseHeaders().add("Retry-After", "7");
                    exchange.sendResponseHeaders(429, -1);
                } else if (failedReads.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                    exchange.sendResponseHeaders(500, -1);
                } else if (path.equals("/v1/ndr")) {
                    sendPage(exchange);
                } else if(path.startsWith("/v1/pincodes/")) {
                    send(exchange,new TmsPort.Serviceability(path.substring("/v1/pincodes/".length()),malformedPin?null:serviceable));
                } else if (path.startsWith("/v1/shipments/")) {
                    beforeShipment.run();
                    String awb = path.substring("/v1/shipments/".length());
                    var history = independentHistory(awb);
                    var last = history.stream().filter(e->e.kind().equals("REATTEMPT")).reduce((a,b)->b).orElse(null);
                    var address=history.stream().filter(e->e.kind().equals("ADDRESS")).reduce((a,b)->b).orElse(null);
                    boolean prepaid=history.stream().anyMatch(e->e.kind().equals("PREPAID"));
                    boolean returned=history.stream().anyMatch(e->e.kind().equals("RTO"));
                    boolean optedOut=history.stream().anyMatch(e->e.kind().equals("OPT_OUT"));
                    send(exchange, new TmsPort.Snapshot(awb, status, activeAttempt,
                            last == null ? unattributedDate : last.date(),
                            last == null ? unattributedSlot : last.slot(), hideHistory ? null : history,
                            prepaid?"PREPAID":"COD",returned,optedOut,address==null?EvidenceDigest.sha256("original synthetic address"):address.bodyDigest()));
                } else {
                    exchange.sendResponseHeaders(404, -1);
                }
            } else if ("POST".equals(exchange.getRequestMethod()) && path.startsWith("/v1/shipments/")) {
                mutate(exchange, path.split("/")[3],path.substring(path.lastIndexOf('/')+1));
            } else {
                exchange.sendResponseHeaders(404, -1);
            }
        }
    }

    private void sendPage(HttpExchange exchange) throws IOException {
        String query = exchange.getRequestURI().getRawQuery();
        int page = Integer.parseInt(query.split("&page=")[1].split("&")[0]);
        List<TmsPort.Ndr> values = query.contains("&awb=")
                ? ndrs.stream().filter(item -> item.awb().equals(query.split("&awb=")[1])).toList() : List.copyOf(ndrs);
        int from = repeatPage ? 0 : Math.min(values.size(), (page - 1) * 50);
        int to = Math.min(values.size(), from + 50);
        send(exchange, new TmsPort.Page(values.subList(from, to), to < values.size() ? page + 1 : null, values.size()));
    }

    private void mutate(HttpExchange exchange, String awb,String operation) throws IOException {
        posts.incrementAndGet();
        atPost.run();
        if (fault == WriteFault.DROP_BEFORE_COMMIT) {
            return;
        }
        String header = exchange.getRequestHeaders().getFirst("Idempotency-Key");
        if (header == null) {
            exchange.sendResponseHeaders(400, -1);
            return;
        }
        UUID token = UUID.fromString(header);
        byte[] wireBody = exchange.getRequestBody().readNBytes(1024);
        ActionChoice.Kind kind=java.util.Arrays.stream(ActionChoice.Kind.values()).filter(k->k.path.equals(operation)).findFirst().orElseThrow();
        String body=new String(wireBody, java.nio.charset.StandardCharsets.UTF_8);
        var tree=json.readTree(body);
        boolean valid=switch(kind){
            case REATTEMPT -> tree.size()==3&&tree.has("date")&&tree.has("slot")&&tree.has("note");
            case ADDRESS -> tree.size()==4&&json.readValue(body,ActionChoice.Address.class).complete();
            case PREPAID -> tree.size()==1&&tree.path("mode").asString().equals("prepaid");
            case RTO -> tree.size()==1&&tree.path("reason").asString().equals("CUSTOMER_REFUSED");
            case OPT_OUT -> tree.isObject()&&tree.size()==0;
        };
        if(!valid){exchange.sendResponseHeaders(400,-1);return;}
        var accepted = new Accepted(awb,body,kind.name());
        Accepted original = requests.putIfAbsent(token, accepted);
        if (original == null) {
            TmsPort.Effect effect;
            if(kind==ActionChoice.Kind.REATTEMPT){
                Request request=json.readValue(wireBody,Request.class);
                effect=new TmsPort.Effect(UUID.randomUUID(),token,activeAttempt,LocalDate.parse(request.date()),request.slot());
            }else{
                effect=new TmsPort.Effect(UUID.randomUUID(),token,activeAttempt,null,null,kind.name(),EvidenceDigest.sha256(body));
            }
            effects.computeIfAbsent(awb, ignored -> new CopyOnWriteArrayList<>()).add(effect);
        } else if (!original.equals(accepted)) {
            exchange.sendResponseHeaders(409, -1);
            return;
        }
        if (fault == WriteFault.COMMIT_AND_DROP) {
            return;
        }
        if (fault == WriteFault.COMMIT_HIDE_HISTORY) {
            hideHistory = true;
        }
        exchange.sendResponseHeaders(204, -1);
    }

    private void send(HttpExchange exchange, Object body) throws IOException {
        byte[] data = json.writeValueAsBytes(body);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, data.length);
        exchange.getResponseBody().write(data);
    }

    public void close() {
        http.stop(0);
        executor.close();
    }
}
