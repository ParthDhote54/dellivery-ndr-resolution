package com.dellivery.reschedule;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bounded, in-memory, session-scoped conversational sliding window (Layer B).
 * Keyed by hashed participant session scope so history never leaks across cases or tenants.
 * Automatically purged on STOP or session revocation. Never persists raw transcripts to DB.
 */
final class SessionConversationMemory {
    private static final int MAX_TURNS_PER_SESSION = 12;
    private static final int MAX_SESSIONS = 256;
    private final Map<String, Deque<ConversationalLlm.Message>> sessions = new ConcurrentHashMap<>();

    List<ConversationalLlm.Message> history(String sessionScope) {
        if (sessionScope == null) return List.of();
        Deque<ConversationalLlm.Message> q = sessions.get(sessionScope);
        if (q == null) return List.of();
        synchronized (q) {
            return List.copyOf(new ArrayList<>(q));
        }
    }

    void append(String sessionScope, String userText, String assistantText) {
        if (sessionScope == null) return;
        if (sessions.size() > MAX_SESSIONS && !sessions.containsKey(sessionScope)) {
            sessions.clear();
        }
        Deque<ConversationalLlm.Message> q = sessions.computeIfAbsent(sessionScope, k -> new ArrayDeque<>());
        synchronized (q) {
            if (userText != null && !userText.isBlank()) {
                q.addLast(new ConversationalLlm.Message("customer", userText));
            }
            if (assistantText != null && !assistantText.isBlank()) {
                q.addLast(new ConversationalLlm.Message("assistant", assistantText));
            }
            while (q.size() > MAX_TURNS_PER_SESSION) {
                q.removeFirst();
            }
        }
    }

    void clear(String sessionScope) {
        if (sessionScope != null) sessions.remove(sessionScope);
    }
}
