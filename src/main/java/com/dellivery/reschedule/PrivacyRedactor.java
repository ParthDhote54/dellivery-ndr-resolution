package com.dellivery.reschedule;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Mandatory pre-egress privacy boundary for external Layer A conversational calls.
 * Never transmits phone numbers, emails, PIN codes, AWBs, UUIDs, tokens, API keys, or address lines.
 */
final class PrivacyRedactor {
    private static final Pattern SECRET = Pattern.compile("(?i)(?:AIza[0-9A-Za-z_-]{20,}|gh[pousr]_[0-9A-Za-z]{20,}|sk-[0-9A-Za-z_-]{20,}|Bearer\\s+[0-9A-Za-z._-]{16,}|[A-Za-z0-9_-]{43})");
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern PHONE = Pattern.compile("(?:\\+?91[\\s-]?)?[6-9][0-9]{9}|\\+?[0-9][0-9\\s-]{8,15}[0-9]");
    private static final Pattern AWB = Pattern.compile("(?i)\\b(?:SYN-[0-9]{1,20}|AWB[-_ ]?[0-9A-Za-z]{4,20})\\b");
    private static final Pattern UUID_PAT = Pattern.compile("(?i)\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b");
    private static final Pattern PIN = Pattern.compile("(?<!\\d)[1-9][0-9]{5}(?!\\d)");
    private static final Pattern ADDRESS_LINE = Pattern.compile("(?i)(?:\\b(?:address|house|flat|apt|apartment|plot|sector|lane|road|rd|street|st|landmark|pata|villa|block|floor)\\b.*\\d|\\b\\d{1,5}[A-Za-z/-]*\\s+(?:main|cross|road|rd|street|st|lane|nagar|colony|enclave|sector|block|phase)\\b|पता|मकान|முகவரி|வீடு)");

    private PrivacyRedactor() {}

    /**
     * Returns empty if the turn must stay strictly local (protected turn, STOP, address payload, or secret).
     * Otherwise returns a redacted, length-bounded text safe for synthetic-demo Layer A egress.
     */
    static Optional<String> sanitizeForSyntheticDemo(String raw, boolean protectedTurn) {
        if (raw == null || raw.isBlank() || protectedTurn || Language.withdrawal(raw)) return Optional.empty();
        String trimmed = raw.strip();
        if (trimmed.length() > 500) trimmed = trimmed.substring(0, 500);
        if (trimmed.toLowerCase(java.util.Locale.ROOT).startsWith("address ") || trimmed.contains("|")) return Optional.empty();
        if (ADDRESS_LINE.matcher(trimmed).find()) return Optional.empty();
        if (SECRET.matcher(trimmed).find()) return Optional.empty();

        String safe = EMAIL.matcher(trimmed).replaceAll("[email]");
        safe = UUID_PAT.matcher(safe).replaceAll("[id]");
        safe = AWB.matcher(safe).replaceAll("[shipment]");
        safe = PHONE.matcher(safe).replaceAll("[phone]");
        safe = PIN.matcher(safe).replaceAll("[pin]");
        return safe.isBlank() ? Optional.empty() : Optional.of(safe);
    }
}
