package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationCandidateDecisionService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationFailClosedResolver;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationRemoderationWorker;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextMessage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationClassifierCandidate;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionResolvedEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationResolutionDomainEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationEventPublisherPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.ModerationDecisionJdbcRepository;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.ModerationRemoderationQueueJdbcRepository;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * EP-08 / H06-05 — the MOD-H06 BDD scenarios against a real Postgres: outage → recovery (Sc. 1), restart
 * (Sc. 2), double processing by two concurrent workers and an already resolved message (Sc. 3).
 *
 * <p>The provider is a switchable fake; queue, decisions, SKIP LOCKED and the append-only schema are real.
 * Only the jobs of each test are claimed: every test drains what other ITs left behind first.
 */
class ModerationQueueRecoveryIT extends AbstractIntegrationIT {

    private static final String COURSE = "curso-h0605";

    @Autowired ModerationRemoderationQueueJdbcRepository queue;
    @Autowired ModerationDecisionJdbcRepository decisions;
    @Autowired TransactionTemplate tx;
    @Autowired ModerationEventPublisherPort realPublisher;

    private final AtomicBoolean providerUp = new AtomicBoolean(true);
    private final List<ModerationDecisionResolvedEvent> events = new CopyOnWriteArrayList<>();

    @BeforeEach
    void drainForeignJobs() {
        jdbc.update("UPDATE llm.moderation_remoderation_queue SET status = 'DONE' WHERE status = 'PENDING'");
        providerUp.set(true);
        events.clear();
    }

    /** Sc. 1 / CA1–CA3 — provider down: PENDING + queued, never ALLOW; back up: final decision + deferred verdict. */
    @Test
    void outageThenRecoveryResolvesThePendingAndEmitsTheVerdict() {
        String key = key("outage");
        providerUp.set(false);

        ModerationDecision held = decide(key);
        assertThat(held.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
        assertThat(held.getDegradationReason()).isEqualTo(ModerationReasonCode.CONTEXTUAL_UNAVAILABLE);
        assertThat(queuedStatus(key)).isEqualTo("PENDING");

        // Still down: the worker retries later and the candidate stays held (CA3).
        ModerationRemoderationWorker worker = worker(queue, decisions, router());
        worker.processQueue();
        assertThat(decisions.findLatestByKey(key)).get()
                .satisfies(d -> assertThat(d.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING));
        assertThat(events).isEmpty();

        providerUp.set(true);
        makeDue(key);
        worker.processQueue();

        assertThat(decisions.findLatestByKey(key)).get().satisfies(d -> {
            assertThat(d.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
            assertThat(d.getSeverity()).isEqualTo("MEDIA");
        });
        assertThat(rows(key)).isEqualTo(2);
        assertThat(supersedesThePending(key)).isTrue();
        assertThat(queuedStatus(key)).isEqualTo("DONE");
        assertThat(events).singleElement().satisfies(e -> {
            assertThat(e.messageId()).isEqualTo(key);
            assertThat(e.decision()).isEqualTo("BLOCK");
            assertThat(e.severity()).isEqualTo("MEDIA");
        });
    }

    /** Sc. 2 / CA4 (must fail if lost) — queued work survives a restart and a fresh worker processes it. */
    @Test
    void queuedWorkSurvivesARestart() {
        List<String> keys = IntStream.range(0, 3).mapToObj(i -> key("restart-" + i)).toList();
        providerUp.set(false);
        keys.forEach(this::decide);

        // "Restart": a brand-new pool, repositories and worker; nothing is shared with the ones that enqueued.
        HikariDataSource live = (HikariDataSource) jdbc.getDataSource();
        JdbcTemplate fresh = new JdbcTemplate(new DriverManagerDataSource(live.getJdbcUrl(), live.getUsername(), live.getPassword()));
        ModerationRemoderationQueueJdbcRepository queueAfter = new ModerationRemoderationQueueJdbcRepository(fresh, json);
        ModerationDecisionJdbcRepository decisionsAfter = new ModerationDecisionJdbcRepository(fresh);
        providerUp.set(true);

        worker(queueAfter, decisionsAfter, router()).processQueue();

        keys.forEach(k -> {
            assertThat(decisionsAfter.findLatestByKey(k)).get()
                    .satisfies(d -> assertThat(d.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK));
            assertThat(queuedStatus(k)).isEqualTo("DONE");
        });
        assertThat(events).extracting(ModerationDecisionResolvedEvent::messageId).containsExactlyInAnyOrderElementsOf(keys);
    }

    /** Sc. 3 (must fail if duplicated) — two workers at once: each job is processed, decided and emitted once. */
    @Test
    void twoConcurrentWorkersNeverProcessTheSameJobTwice() throws Exception {
        List<String> keys = IntStream.range(0, 40).mapToObj(i -> key("concurrent-" + i)).toList();
        keys.forEach(k -> pendingAndQueued(k));
        // A slow provider widens the window in which a second worker could grab a job already taken.
        // Batch of 2 (not 50): with a batch larger than the queue the first worker claims everything in one
        // statement and the second one idles, so nothing would actually race.
        java.util.Set<String> classifyingThreads = java.util.concurrent.ConcurrentHashMap.newKeySet();
        RoundRobinModerationRouter slow = new RoundRobinModerationRouter(List.of(new ModerationClassifierCandidate("fake",
                request -> {
                    classifyingThreads.add(Thread.currentThread().getName());
                    sleep(40);
                    return ClassificationResult.block("harassment", 0.74, "fake");
                })), provider -> true);
        ModerationRemoderationWorker.QueueSettings small = new ModerationRemoderationWorker.QueueSettings(2, 5, 0, 0);
        ModerationRemoderationWorker first = worker(queue, decisions, slow, recordingPublisher(), small);
        ModerationRemoderationWorker second = worker(queue, decisions, slow, recordingPublisher(), small);

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<?>> runs = List.of(
                    pool.submit(() -> drain(first, start)),
                    pool.submit(() -> drain(second, start)));
            start.countDown();
            for (Future<?> run : runs) {
                run.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(classifyingThreads).as("both workers really took part in the race").hasSize(2);
        keys.forEach(k -> {
            assertThat(rows(k)).as("rows of %s", k).isEqualTo(2);
            assertThat(queuedStatus(k)).isEqualTo("DONE");
        });
        assertThat(events).extracting(ModerationDecisionResolvedEvent::messageId)
                .as("one deferred verdict per message")
                .containsExactlyInAnyOrderElementsOf(keys);
    }

    /** Sc. 3 / CA5 — a message already resolved is picked again: no other decision and no second verdict. */
    @Test
    void anAlreadyResolvedMessageIsNotDecidedAgain() {
        String key = key("resolved");
        pendingAndQueued(key);
        decisions.insertSuperseding(key, ModerationDecision.allow(key, new ModerationDecision.ClassifierRun(ModerationReasonCode.CLEAN, "fake", 5), "h", "BAJA"),
                COURSE, null, null);

        worker(queue, decisions, router()).processQueue();

        assertThat(rows(key)).isEqualTo(2);
        assertThat(decisions.findLatestByKey(key)).get()
                .satisfies(d -> assertThat(d.getDecision()).isEqualTo(ModerationDecisionEnum.ALLOW));
        assertThat(queuedStatus(key)).isEqualTo("DONE");
        assertThat(events).isEmpty();
    }

    /** Outage longer than the retries: the held message is closed with a default BLOCK and the verdict is emitted. */
    @Test
    void exhaustedAttemptsCloseTheMessageWithADefaultBlockAndTheVerdict() {
        String key = key("exhausted");
        providerUp.set(false);
        decide(key);
        ModerationRemoderationWorker worker = worker(queue, decisions, router(), recordingPublisher(),
                new ModerationRemoderationWorker.QueueSettings(50, 2, 5, 5));

        worker.processQueue();
        assertThat(queuedStatus(key)).as("first failure is only retried").isEqualTo("PENDING");
        makeDue(key);
        worker.processQueue();

        assertThat(decisions.findLatestByKey(key)).get().satisfies(d -> {
            assertThat(d.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
            assertThat(d.getSeverity()).isEqualTo("MEDIA");
            assertThat(d.getDegradationReason()).isEqualTo(ModerationReasonCode.CONTEXTUAL_UNAVAILABLE);
        });
        assertThat(rows(key)).isEqualTo(2);
        assertThat(supersedesThePending(key)).isTrue();
        assertThat(queuedStatus(key)).isEqualTo("FAILED");
        assertThat(events).singleElement().satisfies(e -> assertThat(e.decision()).isEqualTo("BLOCK"));
    }

    /** The TTL expiry gives the same final answer, in one transaction with the queue state. */
    @Test
    void ttlExpiryClosesTheMessageWithADefaultBlockToo() {
        String key = key("ttl");
        providerUp.set(false);
        decide(key);
        jdbc.update("UPDATE llm.moderation_remoderation_queue SET enqueued_at = now() - interval '25 hours' WHERE message_id = ?", key);
        ModerationEventPublisherPort publisher = recordingPublisher();
        var expiry = new ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationRemoderationExpiryWorker(
                queue, java.time.Duration.ofHours(24), new SimpleMeterRegistry(),
                new ModerationFailClosedResolver(decisions, publisher), tx, 100);

        expiry.expire();

        assertThat(decisions.findLatestByKey(key)).get()
                .satisfies(d -> assertThat(d.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK));
        assertThat(queuedStatus(key)).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT candidate FROM llm.moderation_remoderation_queue WHERE message_id = ?", String.class, key)).isEmpty();
        assertThat(events).singleElement().satisfies(e -> assertThat(e.decision()).isEqualTo("BLOCK"));
    }

    /** One job that cannot be closed (outbox down for it) stays PENDING and the rest still expire. */
    @Test
    void aBrokenExpiredJobDoesNotBlockTheOthers() {
        String broken = key("ttl-broken");
        String fine = key("ttl-fine");
        providerUp.set(false);
        decide(broken);
        decide(fine);
        jdbc.update("UPDATE llm.moderation_remoderation_queue SET enqueued_at = now() - interval '25 hours' WHERE message_id IN (?, ?)", broken, fine);
        ModerationEventPublisherPort flaky = new ModerationEventPublisherPort() {
            @Override
            public void publishMessageUnblocked(ModerationResolutionDomainEvent event) {
            }

            @Override
            public void publishDecisionResolved(ModerationDecisionResolvedEvent event) {
                if (event.messageId().equals(broken)) {
                    throw new IllegalStateException("outbox down");
                }
                events.add(event);
            }
        };
        var expiry = new ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationRemoderationExpiryWorker(
                queue, java.time.Duration.ofHours(24), new SimpleMeterRegistry(),
                new ModerationFailClosedResolver(decisions, flaky), tx, 100);

        expiry.expire();

        assertThat(queuedStatus(fine)).isEqualTo("FAILED");
        assertThat(decisions.findLatestByKey(fine)).get()
                .satisfies(d -> assertThat(d.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK));
        assertThat(queuedStatus(broken)).as("rolled back: it is retried on the next pass").isEqualTo("PENDING");
        assertThat(rows(broken)).isEqualTo(1);
        assertThat(events).extracting(ModerationDecisionResolvedEvent::messageId).containsExactly(fine);
    }

    /** The default BLOCK never overrides a verdict the message already got by another way. */
    @Test
    void expiryClosesDoneAMessageThatAlreadyHasAVerdict() {
        String key = key("ttl-resolved");
        pendingAndQueued(key);
        decisions.insertSuperseding(key, ModerationDecision.allow(key, new ModerationDecision.ClassifierRun(ModerationReasonCode.CLEAN, "fake", 5), "h", "BAJA"),
                COURSE, null, null);
        jdbc.update("UPDATE llm.moderation_remoderation_queue SET enqueued_at = now() - interval '25 hours' WHERE message_id = ?", key);
        var expiry = new ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationRemoderationExpiryWorker(
                queue, java.time.Duration.ofHours(24), new SimpleMeterRegistry(),
                new ModerationFailClosedResolver(decisions, recordingPublisher()), tx, 100);

        expiry.expire();

        assertThat(queuedStatus(key)).isEqualTo("DONE");
        assertThat(decisions.findLatestByKey(key)).get()
                .satisfies(d -> assertThat(d.getDecision()).isEqualTo(ModerationDecisionEnum.ALLOW));
        assertThat(rows(key)).isEqualTo(2);
        assertThat(events).isEmpty();
    }

    /** The core guarantee of the PR against the real database: the verdict row and the outbox row commit together. */
    @Test
    void finalDecisionAndOutboxEventCommitTogether() {
        String key = key("outbox");
        pendingAndQueued(key);
        ModerationRemoderationWorker worker = worker(queue, decisions, router(), realPublisher,
                new ModerationRemoderationWorker.QueueSettings(50, 5, 0, 0));

        worker.processQueue();

        assertThat(rows(key)).isEqualTo(2);
        assertThat(queuedStatus(key)).isEqualTo("DONE");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM llm.event_outbox WHERE event_type = 'MODERATION_DECISION_RESOLVED' AND message_key = ?",
                Integer.class, key)).isEqualTo(1);
        var payload = jdbc.queryForMap(
                "SELECT payload->>'messageId' AS message_id, payload->>'decision' AS decision, payload->>'severity' AS severity,"
                        + " payload->>'decisionId' AS decision_id, payload->>'resolvedAt' AS resolved_at"
                        + " FROM llm.event_outbox WHERE event_type = 'MODERATION_DECISION_RESOLVED' AND message_key = ?", key);
        assertThat(payload.get("message_id")).isEqualTo(key);
        assertThat(payload.get("decision")).isEqualTo(decisions.findLatestByKey(key).orElseThrow().getDecision().name());
        assertThat(payload.get("severity")).isEqualTo("MEDIA");
        assertThat(java.util.UUID.fromString((String) payload.get("decision_id")))
                .isEqualTo(decisions.findLatestByKey(key).orElseThrow().getIncidentId());
        assertThat(java.time.OffsetDateTime.parse((String) payload.get("resolved_at"))).isNotNull();
    }

    /** If the event cannot be written, the final decision and DONE roll back: no verdict is lost or half-applied. */
    @Test
    void aFailingOutboxRollsTheFinalDecisionBack() {
        String key = key("rollback");
        pendingAndQueued(key);
        ModerationEventPublisherPort failing = new ModerationEventPublisherPort() {
            @Override
            public void publishMessageUnblocked(ModerationResolutionDomainEvent event) {
            }

            @Override
            public void publishDecisionResolved(ModerationDecisionResolvedEvent event) {
                throw new IllegalStateException("outbox down");
            }
        };
        ModerationRemoderationWorker worker = worker(queue, decisions, router(), failing,
                new ModerationRemoderationWorker.QueueSettings(50, 5, 0, 0));

        worker.processQueue();

        assertThat(rows(key)).as("only the PENDING: the final row rolled back").isEqualTo(1);
        assertThat(queuedStatus(key)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM llm.event_outbox WHERE event_type = 'MODERATION_DECISION_RESOLVED' AND message_key = ?",
                Integer.class, key)).isZero();
    }

    /** The real backoff against Postgres: the retry is deferred, so an immediate second pass does not touch it. */
    @Test
    void aDeferredRetryIsNotClaimedBeforeItsBackoffElapses() {
        String key = key("backoff");
        providerUp.set(false);
        decide(key);
        ModerationRemoderationWorker worker = worker(queue, decisions, router(), recordingPublisher(),
                new ModerationRemoderationWorker.QueueSettings(50, 5, 60_000, 300_000));

        worker.processQueue();
        worker.processQueue();

        assertThat(jdbc.queryForObject("SELECT attempts FROM llm.moderation_remoderation_queue WHERE message_id = ?", Integer.class, key))
                .as("the second pass found nothing due").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT next_attempt_at > now() + interval '30 seconds' FROM llm.moderation_remoderation_queue WHERE message_id = ?",
                Boolean.class, key)).isTrue();
    }

    // ---- helpers ----

    private static String key(String name) {
        return "it-h0605-" + name + "-" + UUID.randomUUID();
    }

    private static ModerationDecisionCommand command(String key, String candidate) {
        return new ModerationDecisionCommand(key, COURSE, new ModerationDecisionCommand.Sender("student", "alumno-1"), candidate, Map.of(), List.of(new ContextMessage(-2, "alumno-2", "¿quién subió el TP?"), new ContextMessage(-1, "alumno-2", "dejá de molestar")));
    }

    private void pendingAndQueued(String key) {
        decisions.insertIfAbsent(ModerationDecision.pending(key, new ModerationDecision.ClassifierRun(ModerationReasonCode.ENGINE_UNAVAILABLE, "none", 800), "h", ModerationReasonCode.CONTEXTUAL_UNAVAILABLE), COURSE, "student", null);
        queue.enqueue(new RemoderationWorkItem(0, key, new RemoderationWorkItem.Origin(COURSE, "alumno-1"), "sos un pelotudo", List.of(), 0));
    }

    private RoundRobinModerationRouter router() {
        return new RoundRobinModerationRouter(List.of(new ModerationClassifierCandidate("fake",
                request -> ClassificationResult.block("harassment", 0.74, "fake"))), provider -> providerUp.get());
    }

    /** decideCandidate is @Transactional in the app; built by hand here, so the test wraps it the same way. */
    private ModerationDecision decide(String key) {
        ModerationCandidateDecisionService service = new ModerationCandidateDecisionService(decisions, queue, router(), severity());
        return tx.execute(status -> service.decideCandidate(command(key, "sos un pelotudo")));
    }

    private ModerationRemoderationWorker worker(ModerationRemoderationQueueJdbcRepository q, ModerationDecisionJdbcRepository d,
                                                RoundRobinModerationRouter router) {
        return worker(q, d, router, recordingPublisher(), new ModerationRemoderationWorker.QueueSettings(50, 5, 0, 0));
    }

    private ModerationRemoderationWorker worker(ModerationRemoderationQueueJdbcRepository q, ModerationDecisionJdbcRepository d,
                                                RoundRobinModerationRouter router, ModerationEventPublisherPort publisher,
                                                ModerationRemoderationWorker.QueueSettings settings) {
        return new ModerationRemoderationWorker(new ModerationRemoderationWorker.Storage(q, d, tx), publisher,
                new ModerationRemoderationWorker.Classifiers(router, severity()), settings, new SimpleMeterRegistry(),
                new ModerationFailClosedResolver(d, publisher));
    }

    private static SeverityClassifier severity() {
        return new SeverityClassifier(Map.of(SeverityClassifier.DEFAULT_PROVIDER_KEY, new SeverityThresholds(0.50, 0.85)));
    }

    private ModerationEventPublisherPort recordingPublisher() {
        return new ModerationEventPublisherPort() {
            @Override
            public void publishMessageUnblocked(ModerationResolutionDomainEvent event) {
            }

            @Override
            public void publishDecisionResolved(ModerationDecisionResolvedEvent event) {
                events.add(event);
            }
        };
    }

    private static void drain(ModerationRemoderationWorker worker, CountDownLatch start) {
        try {
            start.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        for (int i = 0; i < 30; i++) {
            worker.processQueue();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void makeDue(String key) {
        jdbc.update("UPDATE llm.moderation_remoderation_queue SET next_attempt_at = now() WHERE message_id = ?", key);
    }

    private int rows(String key) {
        return jdbc.queryForObject("SELECT count(*) FROM llm.moderation_decisions WHERE message_id = ?", Integer.class, key);
    }

    private String queuedStatus(String key) {
        return jdbc.queryForObject("SELECT status FROM llm.moderation_remoderation_queue WHERE message_id = ?", String.class, key);
    }

    private boolean supersedesThePending(String key) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM llm.moderation_decisions f
                               JOIN llm.moderation_decisions p ON f.supersedes_id = p.id
                               WHERE f.message_id = ? AND p.decision = 'PENDING')
                """, Boolean.class, key));
    }
}
