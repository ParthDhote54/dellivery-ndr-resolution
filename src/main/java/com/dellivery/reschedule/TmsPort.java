package com.dellivery.reschedule;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

interface TmsPort {
    record Ndr(UUID id, String awb, UUID contact, int attempt, String reason, Instant observedAt,
               String brand, String language, String sourceCity) {
        Ndr(UUID id, String awb, UUID contact, int attempt, String reason, Instant observedAt, String brand, String language) {
            this(id,awb,contact,attempt,reason,observedAt,brand,language,null);
        }
        Ndr(UUID id, String awb, UUID contact, int attempt, String reason, Instant observedAt) {
            this(id, awb, contact, attempt, reason, observedAt, "STANDARD", "EN");
        }
    }
    record Page(List<Ndr> data, Integer next_page, int total) {}
    record Snapshot(String awb, String status, int attempt, LocalDate bookedDate, String bookedSlot,
                    List<Effect> history, String paymentMode, Boolean returned, Boolean optedOut, String addressDigest) {
        Snapshot(String awb, String status, int attempt, LocalDate date, String slot, List<Effect> history) {
            this(awb, status, attempt, date, slot, history, null, null, null, null);
        }
    }
    record Effect(UUID id, UUID request, int attempt, LocalDate date, String slot, String kind, String bodyDigest) {
        Effect(UUID id, UUID request, int attempt, LocalDate date, String slot) {
            this(id, request, attempt, date, slot, "REATTEMPT", null);
        }
    }
    record Serviceability(String pincode, Boolean serviceable) {}

    enum Fault { THROTTLED, UNAVAILABLE, REJECTED, MALFORMED }
    final class Failure extends RuntimeException {
        private final Fault fault;
        private final Duration cooldown;

        Failure(Fault fault, Duration cooldown) {
            super(fault.name());
            this.fault = fault;
            this.cooldown = cooldown;
        }

        Fault fault() { return fault; }
        Duration cooldown() { return cooldown; }
    }

    Page page(int page, String awb);
    Snapshot shipment(String awb);
    Serviceability serviceability(String pincode);
    void mutate(String awb, UUID key, ActionChoice.Kind kind, String canonicalBody);
    default void reattempt(String awb, UUID key, String canonicalBody) {
        mutate(awb, key, ActionChoice.Kind.REATTEMPT, canonicalBody);
    }
}
