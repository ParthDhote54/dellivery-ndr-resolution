package com.dellivery.reschedule;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.EnumMap;
import java.util.regex.Pattern;

final class SchedulingPolicy {
    enum Slot { MORNING, AFTERNOON, EVENING }

    record Choice(LocalDate date, Slot slot) {
        String recap(int revision) {
            return "Confirm " + revision + " " + date + " " + slot.name().toLowerCase(Locale.ROOT);
        }

        String body() {
            return """
                    {"date":"%s","slot":"%s","note":"Confirmed delivery window"}                    """.formatted(date, slot.name().toLowerCase(Locale.ROOT)).strip();
        }
    }

    enum Kind { STOP, PREFERENCE, CONFIRM, CLARIFY }
    record Input(Kind kind, Choice choice, int revision) {}

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final Pattern CONFIRM = Pattern.compile("confirm ([1-9][0-9]{0,8}) (\\d{4}-\\d{2}-\\d{2}) (morning|afternoon|evening)");
    private static final Pattern PREFERENCE = Pattern.compile("(?:(day after tomorrow|tomorrow|today|monday|tuesday|wednesday|thursday|friday|saturday|sunday|\\d{4}-\\d{2}-\\d{2}) )?(morning|afternoon|evening)");
    private static final Input CLARIFY = new Input(Kind.CLARIFY, null, 0);
    private final Clock clock;
    private final Map<Slot, LocalTime> cutoffs;

    SchedulingPolicy(Clock clock) {
        this(clock, Map.of());
    }

    SchedulingPolicy(Clock clock, Map<Slot, LocalTime> cutoffs) {
        this.clock = clock;
        this.cutoffs = Map.copyOf(cutoffs);
    }

    static SchedulingPolicy fromCutoffs(Clock clock, String configured) {
        var cutoffs = new EnumMap<Slot, LocalTime>(Slot.class);
        if (!configured.isBlank()) {
            for (String item : configured.split(",", -1)) {
                String[] pair = item.strip().split("=", -1);
                if (pair.length != 2 || !pair[1].matches("(?:[01][0-9]|2[0-3]):[0-5][0-9]"))
                    throw new IllegalArgumentException("Expected same-day cutoff: slot=HH:mm IST");
                var slot = slot(pair[0]);
                if (cutoffs.putIfAbsent(slot, LocalTime.parse(pair[1])) != null)
                    throw new IllegalArgumentException("Duplicate same-day slot cutoff");
            }
        }
        return new SchedulingPolicy(clock, cutoffs);
    }

    Input parse(String input, Choice current) {
        if (input == null || input.length() > 144) {
            return CLARIFY;
        }
        String text = input.strip().toLowerCase(Locale.ROOT);
        if (text.equals("stop")) {
            return new Input(Kind.STOP, null, 0);
        }
        try {
            var confirm = CONFIRM.matcher(text);
            if (confirm.matches()) {
                return new Input(Kind.CONFIRM, new Choice(LocalDate.parse(confirm.group(2)), slot(confirm.group(3))),
                        Integer.parseInt(confirm.group(1)));
            }
            var preference = PREFERENCE.matcher(text);
            if (preference.matches()) {
                var day = preference.group(1);
                LocalDate date = day == null ? (current == null ? null : current.date()) : date(day);
                if (date != null) {
                    return new Input(Kind.PREFERENCE, new Choice(date, slot(preference.group(2))), 0);
                }
            }
        } catch (DateTimeParseException invalidDate) {
            return CLARIFY;
        }
        return CLARIFY;
    }

    boolean allowed(Choice choice) {
        return eligible(choice.date(), choice.slot(), ZonedDateTime.now(clock.withZone(IST)));
    }

    boolean allowedDate(LocalDate date) {
        return !availableSlots(date).isEmpty();
    }

    List<Slot> availableSlots(LocalDate date) {
        var now = ZonedDateTime.now(clock.withZone(IST));
        return Arrays.stream(Slot.values()).filter(slot -> eligible(date, slot, now)).toList();
    }

    private boolean eligible(LocalDate date, Slot slot, ZonedDateTime now) {
        var today = now.toLocalDate();
        if (date.isBefore(today) || date.isAfter(today.plusDays(3)) || date.getDayOfWeek() == DayOfWeek.SUNDAY)
            return false;
        if (date.isAfter(today)) return true;
        // An absent cutoff never grants same-day authority. The cutoff instant itself is closed.
        var cutoff = cutoffs.get(slot);
        return cutoff != null && now.toLocalTime().isBefore(cutoff);
    }

    LocalDate date(String day) {
        LocalDate today = today();
        return switch (day) {
            case "today" -> today;
            case "tomorrow" -> today.plusDays(1);
            case "day after tomorrow" -> today.plusDays(2);
            case "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday" ->
                    today.plusDays(Math.floorMod(DayOfWeek.valueOf(day.toUpperCase(Locale.ROOT)).getValue()
                            - today.getDayOfWeek().getValue(), 7));
            default -> LocalDate.parse(day);
        };
    }

    LocalDate today() {
        return LocalDate.now(clock.withZone(IST));
    }

    private static Slot slot(String word) {
        return Slot.valueOf(word.toUpperCase(Locale.ROOT));
    }
}
