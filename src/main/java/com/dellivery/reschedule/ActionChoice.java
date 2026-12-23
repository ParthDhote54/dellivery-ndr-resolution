package com.dellivery.reschedule;

import java.util.Locale;
import tools.jackson.databind.json.JsonMapper;

record ActionChoice(Kind kind, SchedulingPolicy.Choice schedule, String addressBody) {
    enum Kind {
        REATTEMPT("reattempt"), ADDRESS("address"), PREPAID("payment-mode"), RTO("rto"), OPT_OUT("opt-out");
        final String path;
        Kind(String path) { this.path = path; }
    }
    record Address(String line1, String landmark, String city, String pincode) {
        private static boolean field(String value, int max) {
            return value != null && !value.isBlank() && value.length() <= max
                    && value.codePoints().noneMatch(Character::isISOControl);
        }
        boolean complete() {
            return field(line1, 120) && field(landmark, 80) && field(city, 60)
                    && pincode != null && pincode.matches("[0-9]{6}");
        }
        @Override public String toString(){return "Protected address fields";}
    }
    private static final JsonMapper JSON = JsonMapper.builder().build();

    static ActionChoice scheduling(SchedulingPolicy.Choice schedule) {
        return new ActionChoice(Kind.REATTEMPT, schedule, null);
    }
    static ActionChoice address(Address address) {
        return address.complete() ? new ActionChoice(Kind.ADDRESS, null, JSON.writeValueAsString(address)) : null;
    }
    static ActionChoice simple(Kind kind) {
        return new ActionChoice(kind, null, null);
    }
    String body() {
        return switch (kind) {
            case REATTEMPT -> schedule.body();
            case ADDRESS -> addressBody;
            case PREPAID -> "{\"mode\":\"prepaid\"}";
            case RTO -> "{\"reason\":\"CUSTOMER_REFUSED\"}";
            case OPT_OUT -> "{}";
        };
    }
    Address address() { return JSON.readValue(addressBody, Address.class); }
    String command(int revision) {
        return kind == Kind.REATTEMPT ? schedule.recap(revision).toLowerCase(Locale.ROOT)
                : "confirm " + revision + " " + kind.name().toLowerCase(Locale.ROOT);
    }
    @Override public String toString(){return "ActionChoice[kind="+kind+", schedule="+schedule+"]";}
}
