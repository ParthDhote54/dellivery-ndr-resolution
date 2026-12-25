package com.dellivery.reschedule;

import java.time.LocalDate;
import java.util.List;

/**
 * Layer A — Provider-agnostic conversational intelligence contract.
 * Implementations NEVER hold mutation tools, database access, or authorization authority.
 */
interface ConversationalLlm {
    record Message(String role, String text) {}

    record TurnContext(
            Language language,
            String caseReason,
            String owner,
            String pendingRecapSummary,
            String verifiedActionSummary,
            boolean canOfferReattempt,
            LocalDate proposedDay,
            LocalDate todayIst,
            List<String> validDates,
            List<Message> recentHistory,
            String redactedUserText
    ) {}

    record ReplyResult(
            boolean ok,
            String reply,
            String failureReason,
            String modelUsed,
            long promptTokens,
            long outputTokens,
            long durationMs
    ) {
        static ReplyResult skipped(String reason) {
            return new ReplyResult(false, null, reason, null, 0, 0, 0);
        }
    }

    default boolean active() { return false; }
    default String providerName() { return "disabled"; }
    default String modelName() { return "none"; }
    ReplyResult respond(TurnContext context);

    ConversationalLlm DISABLED = context -> ReplyResult.skipped("DISABLED");
}
