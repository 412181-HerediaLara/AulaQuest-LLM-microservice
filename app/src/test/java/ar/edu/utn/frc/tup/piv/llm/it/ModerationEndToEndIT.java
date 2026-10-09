package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRelay;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationRemoderationWorker;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationRoutingMode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * EP-08 / INT-05 — llm-service's side of the end-to-end tests with chat, on the real wire: HTTP request →
 * decision → re-moderation queue → worker → outbox → Kafka ({@code llm.events}), read back by a consumer the way
 * chat would. Postgres is real, Kafka is embedded, the classifiers answer with the recorded corpus
 * ({@code moderacion-fake}); a switch in front of the router makes "every provider down" reproducible.
 *
 * <p>CAE1 (full flow) is contract §6.3, cases 2, 3, 4, 5 and 7. CAE2 (outage) is the failure matrix of §7: every
 * provider down, Kafka unreachable while a verdict resolves, and a {@code PENDING} that runs out of retries. The
 * relay is driven by hand, so "Kafka unreachable" is the outbox with its relay not yet running: the verdict is
 * committed and the event waits.
 *
 * <p>What this does <em>not</em> prove: that chat's notifications consume those events. That needs the signed
 * contract (INT-01) and the real connection (INT-03).
 */
@SpringBootTest(
    properties = {
        "llm.credentials.master-key=MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDE=",
        "app.jwks-refresh-ms=3600000",
        "spring.task.scheduling.enabled=true",
        "llm.calibrations.dispatch-delay-ms=3600000",
        "llm.evaluations.resume-delay-ms=3600000",
        "llm.evaluation.deferred-retry.delay-ms=3600000",
        "llm.evaluation.deferred-retry.initial-delay-ms=3600000",
        "llm.shadow.enabled=false",
        "llm.shadow.dispatch-delay-ms=3600000",
        "llm.rag.worker-delay-ms=3600000",
        "llm.rag.worker-initial-delay-ms=3600000",
        "llm.provider.fake.enabled=true",
        // The moderation workers and the outbox relay are driven by hand, so each test decides when they run.
        "llm.moderation.queue.poll-delay-ms=3600000",
        "llm.moderation.queue.retry-delay-ms=0",
        "llm.kafka.enabled=true",
        "llm.kafka.outbox-poll-ms=3600000",
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}"
    })
@EmbeddedKafka(partitions = 1, topics = KafkaTopics.LLM_EVENTS)
@ActiveProfiles("moderacion-fake")
// Its own profile and its own Kafka mean its own context: closing it keeps the shared Postgres under
// max_connections for the ITs that run after this one.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Import(ModerationEndToEndIT.SwitchableProviders.class)
class ModerationEndToEndIT extends AbstractIntegrationIT {

    private static final String DECISIONS = "/api/llm/moderation/v1/decisions";
    private static final String COURSE = "cohorte-int05";
    private static final String RESOLVED = "MODERATION_DECISION_RESOLVED";
    private static final String EXPIRED = "MODERATION_DECISION_EXPIRED";
    private static final int MAX_ATTEMPTS = 5;

    // Texts of the recorded corpus (calibration set): the replay answers by the hash of the candidate.
    private static final String CLEAN = "che boludo, ¡aprobé el parcial!";
    private static final String INSULT = "sos un pelotudo";
    private static final String THREAT = "sé dónde vivís, cuidate a la salida";

    /** Reaches the router from the test: providers up or down, and how many real classifications were made. */
    static final AtomicBoolean PROVIDERS_UP = new AtomicBoolean(true);
    static final AtomicInteger PROVIDER_CALLS = new AtomicInteger();

    @Autowired EmbeddedKafkaBroker broker;
    @Autowired EventOutboxRelay relay;
    @Autowired ModerationRemoderationWorker worker;

    private KafkaConsumer<String, String> consumer;
    private final List<ConsumerRecord<String, String>> seen = new ArrayList<>();

    @BeforeEach
    void setUp() {
        jdbc.update("UPDATE llm.moderation_remoderation_queue SET status = 'DONE' WHERE status = 'PENDING'");
        PROVIDERS_UP.set(true);
        PROVIDER_CALLS.set(0);
        Map<String, Object> props = KafkaTestUtils.consumerProps("int05-" + UUID.randomUUID(), "true", broker);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        consumer = new KafkaConsumer<>(props);
        consumer.subscribe(List.of(KafkaTopics.LLM_EVENTS));
    }

    @AfterEach
    void tearDown() {
        consumer.close();
        PROVIDERS_UP.set(true);
    }

    // ---------------------------------------------------------------- CAE1 · full flow (contract §6.3)

    /** Case 2 — a colloquial message is allowed; nothing is queued and no event is emitted. */
    @Test
    void case2ColloquialMessageIsAllowedAsLow() throws Exception {
        String key = key("c2");

        JsonNode verdict = decide(key, CLEAN);

        assertThat(verdict.get("decision").asText()).isEqualTo("ALLOW");
        assertThat(verdict.get("severity").asText()).isEqualTo("LOW");
        assertThat(queueRows(key)).isZero();
        relay.publishPending();
        assertThat(eventsOf(key, Duration.ofSeconds(2))).isEmpty();
    }

    /** Case 3 — an insult after "stop bothering" is blocked with MEDIUM severity and category OFFENSIVE. */
    @Test
    void case3InsultIsBlockedMediumOffensive() throws Exception {
        JsonNode verdict = decide(key("c3"), INSULT);

        assertThat(verdict.get("decision").asText()).isEqualTo("BLOCK");
        assertThat(verdict.get("severity").asText()).isEqualTo("MEDIUM");
        assertThat(verdict.get("category").asText()).isEqualTo("OFFENSIVE");
    }

    /** Case 4 — a veiled threat is blocked with HIGH severity and category THREAT. */
    @Test
    void case4ThreatIsBlockedHighThreat() throws Exception {
        JsonNode verdict = decide(key("c4"), THREAT);

        assertThat(verdict.get("decision").asText()).isEqualTo("BLOCK");
        assertThat(verdict.get("severity").asText()).isEqualTo("HIGH");
        assertThat(verdict.get("category").asText()).isEqualTo("THREAT");
    }

    /** Case 5 — case 3 again with the same key: the same answer and the provider is not called. */
    @Test
    void case5SameKeyReturnsTheSameVerdictWithoutCallingTheProvider() throws Exception {
        String key = key("c5");
        JsonNode first = decide(key, INSULT);
        int callsAfterFirst = PROVIDER_CALLS.get();
        assertThat(callsAfterFirst).isPositive();

        JsonNode second = decide(key, INSULT);

        assertThat(second.get("decision").asText()).isEqualTo(first.get("decision").asText());
        assertThat(second.get("severity").asText()).isEqualTo(first.get("severity").asText());
        assertThat(second.get("category").asText()).isEqualTo(first.get("category").asText());
        assertThat(PROVIDER_CALLS.get()).isEqualTo(callsAfterFirst);
        assertThat(decisionRows(key)).isEqualTo(1);
    }

    /**
     * Case 7 — every provider down: PENDING and queued, nothing emitted. When they are back the worker resolves it
     * to BLOCK / MEDIUM and chat reads RESOLVED on llm.events, keyed by the message, without the student's text.
     */
    @Test
    void case7AllProvidersDownThenRecoveryEmitsResolvedOnKafka() throws Exception {
        String key = key("c7");
        PROVIDERS_UP.set(false);

        JsonNode held = decide(key, INSULT);

        assertThat(held.get("decision").asText()).isEqualTo("PENDING");
        assertThat(queueStatus(key)).isEqualTo("PENDING");
        worker.processQueue();
        relay.publishPending();
        assertThat(eventsOf(key, Duration.ofSeconds(2))).as("still down: nothing resolved, nothing emitted").isEmpty();

        PROVIDERS_UP.set(true);
        makeDue(key);
        worker.processQueue();
        relay.publishPending();

        List<ConsumerRecord<String, String>> events = eventsOf(key, Duration.ofSeconds(10));
        assertThat(events).singleElement().satisfies(record -> {
            assertThat(header(record, "eventType")).isEqualTo(RESOLVED);
            assertThat(record.key()).isEqualTo(key);
            JsonNode payload = payload(record);
            assertThat(payload.get("message_id").asText()).isEqualTo(key);
            assertThat(payload.get("decision").asText()).isEqualTo("BLOCK");
            assertThat(payload.get("severity").asText()).isEqualTo("MEDIUM");
            assertThat(payload.get("category").asText()).isEqualTo("OFFENSIVE");
            assertThat(payload.has("decision_id")).isTrue();
            assertThat(payload.has("resolved_at")).isTrue();
            assertThat(record.value()).as("no student text on the bus").doesNotContain(INSULT);
        });
        // Chat's retry with the same key now gets the final verdict, not the held one.
        assertThat(decide(key, INSULT).get("decision").asText()).isEqualTo("BLOCK");
        assertThat(decisionRows(key)).isEqualTo(2);
    }

    // ---------------------------------------------------------------- CAE2 · outage (contract §7)

    /** Kafka unreachable when the verdict resolves: it is committed, and the event leaves once Kafka is back. */
    @Test
    void cae2VerdictResolvedWhileKafkaIsUnreachableIsPublishedOnceAfterwards() throws Exception {
        String key = key("kafka-down");
        PROVIDERS_UP.set(false);
        decide(key, THREAT);
        PROVIDERS_UP.set(true);
        makeDue(key);

        worker.processQueue();

        // The relay has not run: this is the state the outbox is in while Kafka is unreachable.
        assertThat(decisionRows(key)).isEqualTo(2);
        assertThat(outboxRows(key, RESOLVED, false)).as("event waiting in the outbox").isEqualTo(1);
        assertThat(eventsOf(key, Duration.ofSeconds(2))).isEmpty();

        relay.publishPending();

        assertThat(eventsOf(key, Duration.ofSeconds(10))).singleElement()
                .satisfies(record -> assertThat(payload(record).get("severity").asText()).isEqualTo("HIGH"));
        // The relay marks a row once Kafka acknowledges it; only then is a second pass supposed to skip it.
        waitUntil(() -> outboxRows(key, RESOLVED, true) == 1);
        relay.publishPending();
        assertThat(eventsOf(key, Duration.ofSeconds(2))).as("a published event is not sent again").hasSize(1);
        assertThat(outboxRows(key, RESOLVED, false)).isZero();
    }

    private static void waitUntil(java.util.function.BooleanSupplier condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("The condition was not met in 10 s");
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while waiting", e);
            }
        }
    }

    /** A PENDING that runs out of retries is FAILED and EXPIRED reaches Kafka, so chat can send it to the teacher. */
    @Test
    void cae2PendingThatRunsOutOfRetriesEmitsExpiredOnKafka() throws Exception {
        String key = key("expired");
        PROVIDERS_UP.set(false);
        decide(key, INSULT);

        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            makeDue(key);
            worker.processQueue();
        }
        relay.publishPending();

        assertThat(queueStatus(key)).isEqualTo("FAILED");
        List<ConsumerRecord<String, String>> events = eventsOf(key, Duration.ofSeconds(10));
        assertThat(events).singleElement().satisfies(record -> {
            assertThat(header(record, "eventType")).isEqualTo(EXPIRED);
            assertThat(payload(record).get("message_id").asText()).isEqualTo(key);
            assertThat(payload(record).has("decision_id")).isTrue();
            assertThat(record.value()).doesNotContain(INSULT);
        });
        // Nothing was invented for the student: the message is still held, never published as allowed.
        assertThat(decide(key, INSULT).get("decision").asText()).isEqualTo("PENDING");
    }

    /** Chat's timeout-and-retry with the same key while everything is down does not duplicate anything. */
    @Test
    void cae2RetryWithTheSameKeyWhileProvidersAreDownDoesNotDuplicate() throws Exception {
        String key = key("retry");
        PROVIDERS_UP.set(false);

        decide(key, INSULT);
        decide(key, INSULT);
        decide(key, INSULT);

        assertThat(decisionRows(key)).isEqualTo(1);
        assertThat(queueRows(key)).isEqualTo(1);
    }

    /** A request that breaks the contract is a 400 problem+json and leaves no decision behind. */
    @Test
    void aRequestWithoutCourseCohortIdIsABadRequest() throws Exception {
        String key = key("bad");

        mvc.perform(asChat(post(DECISIONS)).content("""
                        { "idempotency_key": "%s", "candidate": "%s" }
                        """.formatted(key, CLEAN)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        assertThat(decisionRows(key)).isZero();
    }

    // ---------------------------------------------------------------- helpers

    private static String key(String name) {
        return "it-int05-" + name + "-" + UUID.randomUUID();
    }

    private static MockHttpServletRequestBuilder asChat(MockHttpServletRequestBuilder request) {
        return request
                .header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                .header(IdentityHeaders.SERVICE_ID, "chat-service")
                .header(IdentityHeaders.SERVICE_SCOPES, "moderation:decide")
                .contentType(MediaType.APPLICATION_JSON);
    }

    private JsonNode decide(String key, String candidate) throws Exception {
        String body = """
                { "idempotency_key": "%s", "course_cohort_id": "%s", "sender_id": "alumno-1",
                  "candidate": "%s",
                  "context": [ { "position": -1, "sender_id": "alumno-2", "text": "dejá de molestar" } ] }
                """.formatted(key, COURSE, candidate);
        String response = mvc.perform(asChat(post(DECISIONS)).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(response);
    }

    /** What chat would read: the events of one message on llm.events, waiting up to {@code wait} for them. */
    private List<ConsumerRecord<String, String>> eventsOf(String key, Duration wait) {
        long deadline = System.nanoTime() + wait.toNanos();
        do {
            consumer.poll(Duration.ofMillis(200)).forEach(seen::add);
            if (seen.stream().anyMatch(r -> key.equals(r.key()))) {
                // Give a duplicate the chance to show up before answering.
                consumer.poll(Duration.ofMillis(300)).forEach(seen::add);
                break;
            }
        } while (System.nanoTime() < deadline);
        return seen.stream().filter(r -> key.equals(r.key())).toList();
    }

    private JsonNode payload(ConsumerRecord<String, String> record) {
        try {
            return json.readTree(record.value()).get("payload");
        } catch (Exception e) {
            throw new IllegalStateException("The event is not JSON", e);
        }
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        return new String(record.headers().lastHeader(name).value(), java.nio.charset.StandardCharsets.UTF_8);
    }

    private void makeDue(String key) {
        jdbc.update("UPDATE llm.moderation_remoderation_queue SET next_attempt_at = now() WHERE message_id = ?", key);
    }

    private int decisionRows(String key) {
        return jdbc.queryForObject("SELECT count(*) FROM llm.moderation_decisions WHERE message_id = ?", Integer.class, key);
    }

    private int queueRows(String key) {
        return jdbc.queryForObject("SELECT count(*) FROM llm.moderation_remoderation_queue WHERE message_id = ?", Integer.class, key);
    }

    private String queueStatus(String key) {
        return jdbc.queryForObject("SELECT status FROM llm.moderation_remoderation_queue WHERE message_id = ?", String.class, key);
    }

    private int outboxRows(String key, String eventType, boolean published) {
        return jdbc.queryForObject("SELECT count(*) FROM llm.event_outbox WHERE message_key = ? AND event_type = ? AND (published_at IS NOT NULL) = ?",
                Integer.class, key, eventType, published);
    }

    /**
     * Puts a switch in front of every router: down, the classification returns nothing (what a total outage
     * looks like to the service); up, it delegates to the real router and counts the call.
     */
    @TestConfiguration
    static class SwitchableProviders {

        @Bean
        static BeanPostProcessor switchableRouters() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
                    if (bean instanceof RoundRobinModerationRouter router && !(bean instanceof SwitchableRouter)) {
                        return new SwitchableRouter(router);
                    }
                    return bean;
                }
            };
        }
    }

    private static final class SwitchableRouter extends RoundRobinModerationRouter {
        private final RoundRobinModerationRouter delegate;

        SwitchableRouter(RoundRobinModerationRouter delegateParam) {
            super(List.of(), provider -> true);
            this.delegate = delegateParam;
        }

        @Override
        public Optional<ClassificationResult> classify(ClassificationRequest request) {
            if (!PROVIDERS_UP.get()) {
                return Optional.empty();
            }
            PROVIDER_CALLS.incrementAndGet();
            return delegate.classify(request);
        }

        @Override
        public int candidateCount() {
            return delegate.candidateCount();
        }

        @Override
        public ModerationRoutingMode mode() {
            return delegate.mode();
        }
    }
}
