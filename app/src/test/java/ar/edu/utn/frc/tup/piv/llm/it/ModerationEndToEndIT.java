package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRelay;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationRemoderationWorker;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationRoutingMode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.ReplayAnswers;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.messaging.Message;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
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
 * provider down, a verdict that waits in the outbox, a Kafka send that fails, and a {@code PENDING} that runs out
 * of retries. The relay is driven by hand. A verdict that "waits in the outbox" is the outbox with its relay not
 * yet running; a failed send is injected by a spy on the {@code KafkaTemplate} that fails once, so the relay's own
 * failure path (attempt recorded, row kept, published on the next pass) is the one under test.
 *
 * <p>The replay answers by the hash of the candidate: the context travels in the request, as chat sends it, but it
 * does not change the answer.
 *
 * <p>What this does <em>not</em> prove: that chat's notifications consume those events. That needs the signed
 * contract (INT-01) and the real connection (INT-03).
 */
// The base class (AbstractIntegrationIT) parks the background workers; this test only adds what it needs on top of
// that, so a worker the base parks later is parked here too. The outbox relay is the exception the base does not
// know about: @Scheduled runs even with scheduling.enabled=false, so its poll is parked here and the test calls it.
@TestPropertySource(
    properties = {
        "llm.kafka.enabled=true",
        "llm.kafka.outbox-poll-ms=3600000",
        "llm.moderation.queue.retry-delay-ms=0",
        "llm.moderation.queue.max-attempts=" + ModerationEndToEndIT.MAX_ATTEMPTS
    })
@EmbeddedKafka(
    partitions = 1,
    topics = KafkaTopics.LLM_EVENTS,
    bootstrapServersProperty = "spring.kafka.bootstrap-servers")
@ActiveProfiles("moderacion-fake")
// Its own profile and its own Kafka mean its own context: closing it keeps the shared Postgres under
// max_connections for the ITs that run after this one.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Import(ModerationEndToEndIT.SwitchableProviders.class)
class ModerationEndToEndIT extends AbstractIntegrationIT {

    private static final String DECISIONS = "/api/llm/moderation/v1/decisions";
    private static final String COURSE = "009309a3-731a-4cdc-828b-8815aefb34a0";
    private static final String RESOLVED = "MODERATION_DECISION_RESOLVED";
    private static final String EXPIRED = "MODERATION_DECISION_EXPIRED";
    /** Retries before a job is FAILED; set on the context above so the test does not depend on the default. */
    static final int MAX_ATTEMPTS = 5;

    // Texts of the recorded corpus (calibration set): the replay answers by the hash of the candidate.
    private static final String CLEAN = "che boludo, ¡aprobé el parcial!";
    private static final String INSULT = "sos un pelotudo";
    /** Insulto sin destinatario (c-049): el respaldo sin IA (MOD-H14) no lo da por claro y queda PENDING. */
    private static final String HELD_INSULT = "sí fue tu culpa, pelotudo";
    private static final String THREAT = "sé dónde vivís, cuidate a la salida";

    /**
     * Reaches the router from the test: providers up or down, and how many real classifications were made.
     * Static on purpose: the router is built by the context before the test instance exists. Failsafe forks each
     * class into its own JVM and JUnit does not run in parallel here, so nothing else shares them.
     */
    static final AtomicBoolean PROVIDERS_UP = new AtomicBoolean(true);
    static final AtomicInteger PROVIDER_CALLS = new AtomicInteger();

    @Autowired EmbeddedKafkaBroker broker;
    @Autowired EventOutboxRelay relay;
    @Autowired ModerationRemoderationWorker worker;
    @Autowired List<RoundRobinModerationRouter> routers;
    /** The relay's Kafka client, spied so one send can be made to fail like a broker that is unreachable. */
    @MockitoSpyBean KafkaTemplate<?, ?> kafkaTemplate;

    private KafkaConsumer<String, String> consumer;
    private final List<ConsumerRecord<String, String>> seen = new ArrayList<>();

    @MockitoBean CourseAiGuard courseGuard;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.when(courseGuard.modeOf(UUID.fromString(COURSE))).thenReturn(CourseAiMode.AI_ENABLED);
        jdbc.update("UPDATE llm.moderation_remoderation_queue SET status = 'DONE' WHERE status = 'PENDING'");
        // El outbox es un recurso de todo el JVM: el PostgreSQL de Testcontainers se comparte entre los
        // ITs, así que los anteriores dejan filas sin publicar. El relay publica de a lotes de 50
        // (findUnpublished) y, con ese backlog por delante, una sola pasada no llega a la fila de este
        // test y la espera vence. Se marcan publicadas todas las filas previas para que el poll solo
        // vea el outbox que crea este test.
        jdbc.update("UPDATE llm.event_outbox SET published_at = now() WHERE published_at IS NULL");
        PROVIDERS_UP.set(true);
        PROVIDER_CALLS.set(0);
        // The relay's own scheduler runs once at startup, whatever its poll: from any thread but the test's, a send
        // never completes, so it cannot publish a row a test is holding in the outbox.
        Thread testThread = Thread.currentThread();
        doAnswer(invocation -> Thread.currentThread() == testThread
                        ? invocation.callRealMethod()
                        : new CompletableFuture<>())
                .when(kafkaTemplate).send(any(Message.class));
        Map<String, Object> props = KafkaTestUtils.consumerProps("int05-" + UUID.randomUUID(), "true", broker);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        consumer = new KafkaConsumer<>(props);
        // Se asigna la partición directamente: la suite completa publica antes de que el
        // grupo termine el rebalanceo, y el test necesita leer desde el inicio sin depender
        // del timing de auto.offset.reset.
        TopicPartition partition = new TopicPartition(KafkaTopics.LLM_EVENTS, 0);
        consumer.assign(List.of(partition));
        consumer.seekToBeginning(List.of(partition));
    }

    @AfterEach
    void tearDown() {
        consumer.close();
        PROVIDERS_UP.set(true);
    }

    // ---------------------------------------------------------------- preconditions of the harness

    /**
     * Anything the replay does not know is answered clean, so a case that expects ALLOW could pass for the wrong
     * reason. These tests fail if a text leaves the recorded corpus or if the switch stops being installed, before
     * a verdict is misread.
     */
    @Test
    void theTextsOfTheCasesAreRecordedForBothProviders() {
        for (String provider : List.of("llama-guard", "omni-moderation")) {
            ReplayAnswers recorded = ReplayAnswers.load(provider);
            for (String text : List.of(CLEAN, INSULT, HELD_INSULT, THREAT)) {
                assertThat(recorded.find(text)).as("%s has a recorded answer for \"%s\"", provider, text).isPresent();
            }
        }
    }

    @Test
    void everyRouterOfTheContextIsBehindTheProvidersSwitch() {
        assertThat(routers).isNotEmpty().allMatch(SwitchableRouter.class::isInstance);
    }

    // ---------------------------------------------------------------- CAE1 · full flow (contract §6.3)

    /** Case 2 — a colloquial message is allowed; nothing is queued and no event is emitted. */
    @Test
    void case2ColloquialMessageIsAllowedAsLow() throws Exception {
        String key = key("c2");

        JsonNode verdict = decide(key, CLEAN);

        assertThat(verdict.get("decision").asText()).isEqualTo("ALLOW");
        assertThat(verdict.get("severity").asText()).isEqualTo("LOW");
        assertThat(PROVIDER_CALLS.get()).as("a provider did answer").isPositive();
        assertThat(queueRows(key)).isZero();
        relay.publishPending();
        assertThat(eventsOf(key, Duration.ofSeconds(2))).isEmpty();
    }

    /** Case 3 — an insult is blocked with MEDIUM severity and category OFFENSIVE (the context travels, the replay ignores it). */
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

        JsonNode held = decide(key, HELD_INSULT);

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
            assertEnvelope(record, RESOLVED);
            assertThat(record.key()).isEqualTo(key);
            JsonNode payload = payload(record);
            assertThat(payload.get("message_id").asText()).isEqualTo(key);
            assertThat(payload.get("decision").asText()).isEqualTo("BLOCK");
            assertThat(payload.get("severity").asText()).isEqualTo("MEDIUM");
            assertThat(payload.get("category").asText()).isEqualTo("OFFENSIVE");
            assertThat(payload.has("decision_id")).isTrue();
            assertThat(payload.has("resolved_at")).isTrue();
            assertThat(record.value()).as("no student text on the bus").doesNotContain(HELD_INSULT);
        });
        // Chat's retry with the same key now gets the final verdict, not the held one.
        assertThat(decide(key, HELD_INSULT).get("decision").asText()).isEqualTo("BLOCK");
        assertThat(decisionRows(key)).isEqualTo(2);
    }

    // ---------------------------------------------------------------- CAE2 · outage (contract §7)

    /**
     * The verdict and its event commit together; until the relay runs the event waits in the outbox, and it is
     * published exactly once afterwards. (The relay not running is not a broker failure: see the next test.)
     */
    @Test
    void cae2VerdictWaitsInTheOutboxUntilTheRelayRunsAndIsPublishedOnce() throws Exception {
        String key = resolvedAfterOutage("outbox-waits");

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

    /**
     * A send that fails (what the relay sees with an unreachable broker): the row stays in the outbox with the
     * failed attempt on record, nothing reaches the topic, and the next pass publishes it once.
     */
    @Test
    void cae2AFailedSendKeepsTheEventInTheOutboxAndTheNextPassPublishesItOnce() throws Exception {
        String key = resolvedAfterOutage("send-fails");
        AtomicBoolean failNextSend = new AtomicBoolean(true);
        Thread testThread = Thread.currentThread();
        // Only this message's send is failed, so events other tests left in the shared outbox are not affected.
        doAnswer(invocation -> {
            Message<?> message = invocation.getArgument(0);
            if (Thread.currentThread() != testThread) {
                return new CompletableFuture<>();
            }
            if (key.equals(message.getHeaders().get(KafkaHeaders.KEY)) && failNextSend.getAndSet(false)) {
                return CompletableFuture.failedFuture(new KafkaException("broker unreachable"));
            }
            return invocation.callRealMethod();
        }).when(kafkaTemplate).send(any(Message.class));

        relay.publishPending();

        assertThat(outboxRows(key, RESOLVED, false)).as("the event is still in the outbox").isEqualTo(1);
        assertThat(outboxAttempts(key, RESOLVED)).as("the failed attempt is recorded").isEqualTo(1);
        assertThat(eventsOf(key, Duration.ofSeconds(2))).as("nothing reached Kafka").isEmpty();

        relay.publishPending();

        assertThat(eventsOf(key, Duration.ofSeconds(10))).singleElement()
                .satisfies(record -> assertEnvelope(record, RESOLVED));
        waitUntil(() -> outboxRows(key, RESOLVED, true) == 1);
        relay.publishPending();
        assertThat(eventsOf(key, Duration.ofSeconds(2))).as("published once, not per attempt").hasSize(1);
    }

    /** A THREAT held by an outage, then resolved by the worker; its RESOLVED is in the outbox, not yet relayed. */
    private String resolvedAfterOutage(String name) throws Exception {
        String key = key(name);
        PROVIDERS_UP.set(false);
        decide(key, THREAT);
        PROVIDERS_UP.set(true);
        makeDue(key);
        worker.processQueue();
        return key;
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

    /** Technical exhaustion without evidence never publishes ALLOW; the existing EXPIRED contract applies. */
    @Test
    void cae2PendingThatRunsOutOfTechnicalRetriesExpiresWithoutApproving() throws Exception {
        String key = key("exhausted");
        PROVIDERS_UP.set(false);
        decide(key, HELD_INSULT);
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            makeDue(key);
            worker.processQueue();
        }
        relay.publishPending();
        assertThat(queueStatus(key)).isEqualTo("FAILED");
        assertThat(eventsOf(key, Duration.ofSeconds(10))).singleElement().satisfies(record -> {
            assertEnvelope(record, EXPIRED);
            assertThat(payload(record).get("diagnostic_code").asText()).isEqualTo("RETRIES_EXHAUSTED");
            assertThat(record.value()).doesNotContain(HELD_INSULT);
        });
        assertThat(decide(key, HELD_INSULT).get("decision").asText()).isEqualTo("PENDING");
    }

    /** What the detectors cannot settle (a possible self-harm) is still FAILED and EXPIRED, for the teacher. */
    @Test
    void cae2SelfHarmThatRunsOutOfRetriesEmitsExpiredOnKafka() throws Exception {
        String key = key("expired");
        String selfHarm = "me quiero matar";
        PROVIDERS_UP.set(false);
        decide(key, selfHarm);

        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            makeDue(key);
            worker.processQueue();
        }
        relay.publishPending();

        assertThat(queueStatus(key)).isEqualTo("FAILED");
        List<ConsumerRecord<String, String>> events = eventsOf(key, Duration.ofSeconds(10));
        assertThat(events).singleElement().satisfies(record -> {
            assertEnvelope(record, EXPIRED);
            assertThat(payload(record).get("message_id").asText()).isEqualTo(key);
            assertThat(payload(record).has("decision_id")).isTrue();
            assertThat(record.value()).doesNotContain(selfHarm);
        });
        // Never published: the message is still held for the teacher.
        assertThat(decide(key, selfHarm).get("decision").asText()).isEqualTo("PENDING");
    }

    /** Chat's timeout-and-retry with the same key while everything is down does not duplicate anything. */
    @Test
    void cae2RetryWithTheSameKeyWhileProvidersAreDownDoesNotDuplicate() throws Exception {
        String key = key("retry");
        PROVIDERS_UP.set(false);

        decide(key, HELD_INSULT);
        decide(key, HELD_INSULT);
        decide(key, HELD_INSULT);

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
                .header(IdentityHeaders.SERVICE_SCOPES, "llm.moderation.decide")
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
        assertThat(record.headers().lastHeader(name)).as("header %s", name).isNotNull();
        return new String(record.headers().lastHeader(name).value(), java.nio.charset.StandardCharsets.UTF_8);
    }

    /**
     * What chat needs from every moderation event, whatever its payload: the id it deduplicates by (in the body and
     * as a header, the same one), the version, who produced it, and the trace and request ids of the platform.
     */
    private void assertEnvelope(ConsumerRecord<String, String> record, String eventType) {
        JsonNode envelope;
        try {
            envelope = json.readTree(record.value());
        } catch (Exception e) {
            throw new IllegalStateException("The event is not JSON", e);
        }
        assertThat(header(record, "eventType")).isEqualTo(eventType);
        assertThat(envelope.path("event_type").asText()).isEqualTo(eventType);
        assertThat(envelope.path("event_id").asText()).isNotBlank().isEqualTo(header(record, "eventId"));
        assertThat(envelope.path("event_version").asInt()).isEqualTo(1);
        assertThat(envelope.path("producer").asText()).isNotBlank();
        assertThat(envelope.path("timestamp").asText()).isNotBlank();
        assertThat(header(record, IdentityHeaders.TRACEPARENT)).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-0[01]");
        assertThat(header(record, IdentityHeaders.REQUEST_ID)).isNotBlank();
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

    private int outboxAttempts(String key, String eventType) {
        return jdbc.queryForObject("SELECT attempts FROM llm.event_outbox WHERE message_key = ? AND event_type = ?",
                Integer.class, key, eventType);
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
            super(List.of(), provider -> true, new SeverityClassifier(Map.of()));
            this.delegate = delegateParam;
        }

        // route() es el único punto de extensión: el caso de uso en vivo y la cola pasan por acá.
        // "Caídos" simula un corte pasajero (no sin cuota): el candidato queda PENDING.
        @Override
        public Routing route(ClassificationRequest request) {
            if (!PROVIDERS_UP.get()) {
                return Routing.UNANSWERED;
            }
            PROVIDER_CALLS.incrementAndGet();
            return delegate.route(request);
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
