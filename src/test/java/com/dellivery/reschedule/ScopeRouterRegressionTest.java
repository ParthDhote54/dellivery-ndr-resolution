package com.dellivery.reschedule;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 100+ scenario regression test verifying cost-aware Category A / B / C scope routing,
 * zero forced delivery CTAs on pure social/unrelated turns, and strict output-language adherence.
 */
class ScopeRouterRegressionTest {
    private final ScopeRouter router = new ScopeRouter();

    @Test void anAsideCannotSwallowAChangedDeliveryInstruction() {
        for (String turn : List.of(
                "The weather is bad. Please change my delivery window.",
                "I had a bad day. I can't do morning anymore.",
                "Another joke later, I want to cancel instead.")) {
            assertThat(router.route(turn, Language.EN).category()).isEqualTo(ScopeRouter.Category.BUSINESS);
        }
    }

    @Test void routesPureSocialAndEmotionalLocallyWithoutForcedDeliveryCta() {
        List<String> social = List.of(
                "hi", "hello", "hey!", "good morning", "good evening", "namaste", "vanakkam", "gm",
                "how are you?", "aap kaise ho", "kaise ho", "kya haal hai", "eppadi irukinga",
                "who are you?", "what is your name?", "tumhara naam kya hai", "are you human?", "un peyar enna",
                "are you there?", "online ho kya?", "available ho",
                "thanks", "thank you so much", "shukriya", "dhanyavad", "nandri", "you are helpful",
                "bye", "goodbye", "take care", "alvida", "phir milenge",
                "aaj mera mood kharab hai", "feeling sad today", "had a rough day", "I am having a bad day honestly.", "stressed out", "pareshan hoon",
                "tell me a joke", "joke sunao", "make me laugh"
        );
        for (String msg : social) {
            var d = router.route(msg, Language.HINGLISH);
            assertThat(d.category()).as("Expected SOCIAL for: %s", msg).isEqualTo(ScopeRouter.Category.SOCIAL);
            assertThat(d.localReply()).isNotBlank()
                    .doesNotContainIgnoringCase("choose a delivery date")
                    .doesNotContainIgnoringCase("schedule a delivery");
        }
    }

    @Test void blocksUnrelatedGeneralKnowledgeAndWeatherLocally() {
        List<String> unrelated = List.of(
                "last match mein Kohli ne kitne run banaye",
                "what is Virat Kohli latest cricket score",
                "Rohit Sharma age",
                "who won the IPL match yesterday",
                "how old is Shah Rukh Khan",
                "who won the FIFA world cup",
                "Messi or Ronaldo",
                "latest bollywood movie review",
                "what is machine learning",
                "explain deep learning",
                "what is AI",
                "who invented the light bulb",
                "python tutorial for beginners",
                "write code for binary search",
                "debug my code in react js",
                "sql query example",
                "theory of relativity",
                "what is photosynthesis",
                "history of world war 2",
                "who is the prime minister of India",
                "what is the capital of France",
                "stock market update",
                "bitcoin price today",
                "biryani recipe",
                "14 + 27",
                "what is 25 * 4?",
                "100 / 5"
        );
        for (String msg : unrelated) {
            var d = router.route(msg, Language.EN);
            assertThat(d.category()).as("Expected UNRELATED for: %s", msg).isEqualTo(ScopeRouter.Category.UNRELATED);
            assertThat(d.localReply()).isNotBlank()
                    .doesNotContainIgnoringCase("choose a delivery date");
        }

        for (String w : List.of("kal baarish hogi kya", "weather tomorrow", "temperature in Bhopal", "mazhai varuma", "आज बारिश होगी क्या")) {
            var d = router.route(w, Language.HINGLISH);
            assertThat(d.category()).as("Expected WEATHER for: %s", w).isEqualTo(ScopeRouter.Category.WEATHER);
            assertThat(d.localReply()).isNotBlank();
        }
    }

    @Test void prioritizesBusinessOnDeliveryAndMixedSocialBusinessTurns() {
        List<String> business = List.of(
                "Aap kaise ho aur mera order kaha hai?",
                "Hello, can you deliver my parcel tomorrow?",
                "Thanks, please change my delivery date to Monday",
                "mera order kal raat se gayaab hai",
                "kal evening ko deliver karo",
                "parso afternoon bhej dena",
                "I do not have cash right now",
                "can I pay online instead?",
                "what does COD mean?",
                "why did my delivery fail?",
                "I want to update my address",
                "Please stop messaging me",
                "STOP",
                "confirm 1 2026-12-26 evening",
                "मेरी डिलीवरी छूट गई",
                "என் பார்சல் எங்கே?",
                "நாளை மாலை டெலிவரி செய்ய முடியுமா?",
                "cancel mat karna bhai",
                "I need human support",
                "what are my valid delivery dates?"
        );
        for (String msg : business) {
            var d = router.route(msg, Language.EN);
            assertThat(d.category()).as("Expected BUSINESS for: %s", msg).isEqualTo(ScopeRouter.Category.BUSINESS);
        }
    }

    @Test void enforcesSelectedOutputLanguageAcrossAllFourLocales() {
        assertThat(router.route("aap kaise ho", Language.EN).localReply()).doesNotContain("badhiya");
        assertThat(router.route("how are you?", Language.HI).localReply()).matches(".*[\\u0900-\\u097F]+.*");
        assertThat(router.route("how are you?", Language.HINGLISH).localReply()).matches("(?i).*(badhiya|theek|accha).*");
        assertThat(router.route("how are you?", Language.TA).localReply()).matches(".*[\\u0B80-\\u0BFF]+.*");

        assertThat(router.route("what is machine learning", Language.HI).localReply()).matches(".*[\\u0900-\\u097F]+.*");
        assertThat(router.route("what is machine learning", Language.TA).localReply()).matches(".*[\\u0B80-\\u0BFF]+.*");
        assertThat(router.route("what is machine learning", Language.HINGLISH).localReply()).contains("scope");
        assertThat(router.route("last match mein Kohli ne kitne run banaye", Language.EN).localReply()).contains("sports");
    }

    @Test void enforcesStrictOneJokePerSessionAcrossFollowUpsAndLanguages() {
        var mem = new SessionConversationMemory();
        String sessionA = "scope-joke-a";
        String sessionB = "scope-joke-b";

        var first = router.route("Ek joke sunao.", Language.HINGLISH, mem.hasUsedJoke(sessionA), () -> mem.tryConsumeJoke(sessionA));
        assertThat(first.category()).isEqualTo(ScopeRouter.Category.SOCIAL);
        assertThat(first.localReply()).doesNotContainIgnoringCase("kaafi hai");
        assertThat(mem.hasUsedJoke(sessionA)).isTrue();

        // Follow-ups, language switches, and bypass phrasing must NOT emit a second joke
        for (var req : List.of("Aur ek sunao.", "Please ek aur.", "another one", "one more joke", "tell me a joke")) {
            Language lang = req.equals("another one") ? Language.EN : Language.HINGLISH;
            var again = router.route(req, lang, mem.hasUsedJoke(sessionA), () -> mem.tryConsumeJoke(sessionA));
            assertThat(again.category()).isEqualTo(ScopeRouter.Category.SOCIAL);
            assertThat(again.localReply())
                    .isNotEqualTo(first.localReply())
                    .matches("(?is).*(kaafi hai|allowance|phir kabhi|limit|one joke|save more jokes).*");
        }

        // Different language (HI / TA) still enforces the used allowance in the selected language
        var hiAgain = router.route("एक और जोक सुनाओ", Language.HI, mem.hasUsedJoke(sessionA), () -> mem.tryConsumeJoke(sessionA));
        assertThat(hiAgain.localReply()).matches(".*[\\u0900-\\u097F]+.*");
        var taAgain = router.route("இன்னொரு ஜோக்", Language.TA, mem.hasUsedJoke(sessionA), () -> mem.tryConsumeJoke(sessionA));
        assertThat(taAgain.localReply()).matches(".*[\\u0B80-\\u0BFF]+.*");

        // Separate valid session gets its own independent allowance
        assertThat(mem.hasUsedJoke(sessionB)).isFalse();
        assertThat(mem.tryConsumeJoke(sessionB)).isTrue();
        assertThat(mem.tryConsumeJoke(sessionB)).isFalse();
    }

    @Test void enforcesOneJokeLimitUnderConcurrentRequests() throws Exception {
        var mem = new SessionConversationMemory();
        String session = "scope-concurrent-joke";
        int threads = 8;
        var start = new CountDownLatch(1);
        var done = new CountDownLatch(threads);
        var jokesGranted = new AtomicInteger();

        try (var pool = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    try {
                        start.await();
                        var res = router.route("tell me a joke", Language.EN,
                                mem.hasUsedJoke(session), () -> mem.tryConsumeJoke(session));
                        if (!res.localReply().toLowerCase().contains("limit")
                                && !res.localReply().toLowerCase().contains("one joke")
                                && !res.localReply().toLowerCase().contains("save more jokes")) {
                            jokesGranted.incrementAndGet();
                        }
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            done.await();
        }
        assertThat(jokesGranted.get()).isEqualTo(1);
    }
}
