package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringRequestStore;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringChangeSet;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringOperationKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Real persistence for the authoring queue and its ChangeSet. */
class AuthoringRequestStoreIT extends AbstractIntegrationIT {
  private static final String SHA = "0".repeat(64);
  private static final UUID IT_ORGANIZATION = UUID.nameUUIDFromBytes("it-org".getBytes());
  private static final int MAX_ATTEMPTS = 3;

  @Autowired
  private AuthoringRequestStore store;
  private final List<UUID> cohorts = new ArrayList<>();

  @BeforeEach
  void seedAuthoringDeployment() {
    seedFakeFunctionAssignment("authoring", "fake-authoring");
  }

  @AfterEach
  void cleanUp() {
    for (UUID cohort : cohorts) {
      jdbc.update("delete from llm.event_outbox where message_key in"
          + " (select id::text from llm.authoring_requests where course_cohort_id = ?)", cohort);
      jdbc.update("delete from llm.authoring_requests where course_cohort_id = ?", cohort);
    }
  }

  @Test
  void idempotencyKeyReturnsTheAlreadyStoredRequest() {
    UUID cohort = UUID.randomUUID();
    UUID teacher = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    var first = store.saveIfAbsent(newRequest(cohort, teacher, challenge, "key-1", "payload-1"));
    var replay = store.saveIfAbsent(newRequest(cohort, teacher, challenge, "key-1", "payload-1"));

    assertThat(first.created()).isTrue();
    assertThat(replay.created()).isFalse();
    assertThat(replay.request().id()).isEqualTo(first.request().id());
    assertThat(replay.payloadSha256()).isEqualTo("payload-1");
  }

  @Test
  void concurrentClaimersCannotExceedTheCohortLimitAndAnotherCohortProgresses()
      throws Exception {
    UUID cohort = UUID.randomUUID();
    UUID teacher = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    for (int i = 0; i < 4; i++) {
      store.saveIfAbsent(newRequest(cohort, teacher, challenge, "key-" + i, "payload-" + i));
    }
    claim();
    claim();

    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<Optional<AuthoringRequest>>> results = new ArrayList<>();
    try {
      for (int i = 0; i < 2; i++) {
        results.add(pool.submit(() -> {
          start.await();
          return store.claimNext(Duration.ofMinutes(1), 3, MAX_ATTEMPTS);
        }));
      }
      start.countDown();
      long claimed = 0;
      for (Future<Optional<AuthoringRequest>> result : results) {
        if (result.get(10, TimeUnit.SECONDS).isPresent()) {
          claimed++;
        }
      }
      assertThat(claimed).isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
    assertThat(activeGenerating(cohort)).isEqualTo(3);

    UUID otherCohort = UUID.randomUUID();
    store.saveIfAbsent(newRequest(otherCohort, teacher, challenge, "other", "payload"));
    var other = store.claimNext(Duration.ofMinutes(1), 3, MAX_ATTEMPTS);
    assertThat(other).isPresent();
    assertThat(other.orElseThrow().courseCohortId()).isEqualTo(otherCohort);
  }

  @Test
  void claimingAnotherCohortDoesNotRewriteASaturatedCohortsPendingRow() {
    UUID saturated = UUID.randomUUID();
    UUID teacher = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    var active = store.saveIfAbsent(
        newRequest(saturated, teacher, challenge, "active", "payload-a")).request();
    jdbc.update(
        "update llm.authoring_requests set status = 'GENERATING', attempt_count = 1,"
            + " lease_until = now() + interval '1 hour' where id = ?",
        active.id());
    var waiting = store.saveIfAbsent(
        newRequest(saturated, teacher, challenge, "waiting", "payload-w")).request();
    jdbc.update(
        "update llm.authoring_requests set next_attempt_at = now() - interval '1 hour'"
            + " where id = ?",
        waiting.id());
    OffsetDateTime before = jdbc.queryForObject(
        "select next_attempt_at from llm.authoring_requests where id = ?",
        OffsetDateTime.class, waiting.id());

    UUID other = UUID.randomUUID();
    store.saveIfAbsent(newRequest(other, teacher, challenge, "other", "payload-o"));
    var claimed = store.claimNext(Duration.ofMinutes(1), 1, MAX_ATTEMPTS);

    assertThat(claimed).isPresent();
    assertThat(claimed.orElseThrow().courseCohortId()).isEqualTo(other);
    assertThat(jdbc.queryForObject(
        "select next_attempt_at from llm.authoring_requests where id = ?",
        OffsetDateTime.class, waiting.id())).isEqualTo(before);
  }

  @Test
  void aBusyCohortLockDoesNotStarveAnotherCohort() throws Exception {
    UUID busy = UUID.randomUUID();
    UUID teacher = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    var expired = store.saveIfAbsent(
        newRequest(busy, teacher, challenge, "busy", "payload-b")).request();
    jdbc.update(
        "update llm.authoring_requests set status = 'GENERATING', attempt_count = 1,"
            + " lease_until = now() - interval '1 second',"
            + " created_at = now() - interval '2 minutes' where id = ?",
        expired.id());
    UUID free = UUID.randomUUID();
    store.saveIfAbsent(newRequest(free, teacher, challenge, "free", "payload-f"));

    try (var blocker = jdbc.getDataSource().getConnection()) {
      blocker.setAutoCommit(false);
      try (var lock = blocker.prepareStatement(
          "select pg_advisory_xact_lock(hashtextextended(?, 0))")) {
        lock.setString(1, busy.toString());
        lock.execute();
      }
      try {
        var claimed = store.claimNext(Duration.ofMinutes(1), 3, MAX_ATTEMPTS);

        assertThat(claimed).isPresent();
        assertThat(claimed.orElseThrow().courseCohortId()).isEqualTo(free);
      } finally {
        blocker.rollback();
      }
    }
  }

  @Test
  void anExpiredLeaseIsRecoveredAndCountsANewAttempt() {
    UUID cohort = UUID.randomUUID();
    UUID teacher = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    var saved = store.saveIfAbsent(newRequest(cohort, teacher, challenge, "lease", "payload"));
    var first = claim();
    expireLease(first.id());

    var second = claim();

    assertThat(second.id()).isEqualTo(saved.request().id());
    assertThat(second.attempts()).isEqualTo(2);
  }

  @Test
  void aStaleCompletionCannotOverwriteTheReclaimedAttempt() {
    UUID cohort = UUID.randomUUID();
    UUID teacher = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    var saved = store.saveIfAbsent(newRequest(cohort, teacher, challenge, "stale", "payload"));
    var first = claim();
    expireLease(first.id());
    var second = claim();
    AuthoringChangeSet changeSet = changeSet(saved.request());

    assertThat(store.markReady(
        first.id(), first.attempts(), ready(changeSet)))
        .isFalse();
    assertThat(store.markReady(
        second.id(), second.attempts(), ready(changeSet)))
        .isTrue();
  }

  @Test
  void anExpiredLeaseCannotSettleWithoutBeingReclaimed() {
    UUID cohort = UUID.randomUUID();
    UUID teacher = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    var saved = store.saveIfAbsent(newRequest(cohort, teacher, challenge, "fenced", "payload"));
    var claimed = claim();
    expireLease(saved.request().id());
    AuthoringChangeSet changeSet = changeSet(saved.request());

    assertThat(store.markReady(saved.request().id(), claimed.attempts(), ready(changeSet)))
        .isFalse();
    assertThat(store.retryLater(
        saved.request().id(), claimed.attempts(),
        Duration.ofSeconds(1), "PROVIDER_TIMEOUT", "timeout"))
        .isFalse();
    assertThat(store.fail(
        saved.request().id(), claimed.attempts(), "INVALID_CHANGE_SET", "invalid"))
        .isFalse();

    assertThat(jdbc.queryForObject(
        "select count(*) from llm.authoring_changesets where request_id = ?",
        Integer.class, saved.request().id())).isZero();
    assertThat(jdbc.queryForObject(
        "select status from llm.authoring_requests where id = ?",
        String.class, saved.request().id())).isEqualTo("GENERATING");
  }

  @Test
  void anExhaustedThirdAttemptCannotBeClaimedAgain() {
    UUID cohort = UUID.randomUUID();
    UUID teacher = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    var saved = store.saveIfAbsent(newRequest(cohort, teacher, challenge, "exhausted", "payload"));
    jdbc.update(
        "update llm.authoring_requests set status = 'GENERATING', attempt_count = 3,"
            + " lease_until = now() - interval '1 second' where id = ?",
        saved.request().id());

    assertThat(store.failExhausted(MAX_ATTEMPTS)).isEqualTo(1);
    assertThat(jdbc.queryForObject(
        "select failure_code from llm.authoring_requests where id = ?",
        String.class, saved.request().id())).isEqualTo("ATTEMPTS_EXHAUSTED");
    assertThat(store.claimNext(Duration.ofMinutes(1), 3, MAX_ATTEMPTS)).isEmpty();
  }

  @Test
  void readyStoresExactlyOneValidatedChangeSetPerRequest() {
    UUID cohort = UUID.randomUUID();
    UUID teacher = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    var saved = store.saveIfAbsent(newRequest(cohort, teacher, challenge, "ready", "payload"));
    var claimed = claim();
    UUID requestId = saved.request().id();
    AuthoringChangeSet changeSet = changeSet(saved.request());
    AuthoringRequestStore.ReadyChangeSet ready = ready(changeSet);

    assertThat(store.markReady(requestId, claimed.attempts(), ready)).isTrue();
    assertThat(store.markReady(requestId, claimed.attempts(), ready)).isFalse();
    AuthoringRequestStore.StoredChangeSet stored =
        store.findChangeSet(requestId).orElseThrow();
    assertThat(stored.deploymentId()).isEqualTo(ready.deploymentId());
    assertThat(stored.provider()).isEqualTo("fake");
    assertThat(stored.modelId()).isEqualTo("model");
  }

  @Test
  void readyEnqueuesOneNotificationWithoutTheChangeSetInTheSameTransaction() {
    UUID cohort = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    var saved = store.saveIfAbsent(
        newRequest(cohort, UUID.randomUUID(), challenge, "ready-event", "payload"));
    var claimed = claim();
    UUID requestId = saved.request().id();

    assertThat(store.markReady(requestId, claimed.attempts(), ready(changeSet(saved.request()))))
        .isTrue();
    assertThat(store.markReady(requestId, claimed.attempts(), ready(changeSet(saved.request()))))
        .isFalse();

    var rows = jdbc.queryForList(
        "select event_type, organization_id, payload::text as payload from llm.event_outbox"
            + " where message_key = ?", requestId.toString());
    assertThat(rows).hasSize(1);
    assertThat(rows.get(0).get("event_type")).isEqualTo("AUTHORING_CHANGESET_READY");
    assertThat(rows.get(0).get("organization_id")).hasToString(IT_ORGANIZATION.toString());
    assertThat((String) rows.get(0).get("payload"))
        .contains("\"request_id\"", "\"course_cohort_id\"", "\"change_set_sha256\"", SHA)
        .doesNotContain("README.md", "failure_code");
  }

  @Test
  void aSettledFailureEnqueuesOneFailedNotificationAndAStaleOneEnqueuesNone() {
    UUID cohort = UUID.randomUUID();
    var saved = store.saveIfAbsent(
        newRequest(cohort, UUID.randomUUID(), UUID.randomUUID(), "fail-event", "payload"));
    var claimed = claim();
    UUID requestId = saved.request().id();

    assertThat(store.fail(requestId, claimed.attempts() + 1, "STALE", "stale")).isFalse();
    assertThat(outboxCount(requestId)).isZero();
    assertThat(store.fail(requestId, claimed.attempts(), "PROVIDER_ERROR", "safe")).isTrue();

    var rows = jdbc.queryForList(
        "select event_type, payload::text as payload from llm.event_outbox where message_key = ?",
        requestId.toString());
    assertThat(rows).hasSize(1);
    assertThat(rows.get(0).get("event_type")).isEqualTo("AUTHORING_CHANGESET_FAILED");
    assertThat((String) rows.get(0).get("payload"))
        .contains("\"failure_code\": \"PROVIDER_ERROR\"").doesNotContain("change_set_sha256");
  }

  @Test
  void exhaustedAttemptsEnqueueAFailedNotificationPerRequest() {
    UUID cohort = UUID.randomUUID();
    var saved = store.saveIfAbsent(
        newRequest(cohort, UUID.randomUUID(), UUID.randomUUID(), "exhausted-event", "payload"));
    UUID requestId = saved.request().id();
    jdbc.update("update llm.authoring_requests set attempt_count = ? where id = ?",
        MAX_ATTEMPTS, requestId);

    assertThat(store.failExhausted(MAX_ATTEMPTS)).isGreaterThanOrEqualTo(1);

    assertThat(jdbc.queryForObject(
        "select event_type from llm.event_outbox where message_key = ?", String.class,
        requestId.toString())).isEqualTo("AUTHORING_CHANGESET_FAILED");
  }

  private int outboxCount(UUID requestId) {
    Integer count = jdbc.queryForObject(
        "select count(*) from llm.event_outbox where message_key = ?", Integer.class,
        requestId.toString());
    return count == null ? 0 : count;
  }

  private AuthoringRequest claim() {
    return store.claimNext(Duration.ofMinutes(1), 3, MAX_ATTEMPTS).orElseThrow();
  }

  private void expireLease(UUID id) {
    jdbc.update(
        "update llm.authoring_requests set lease_until = now() - interval '1 second'"
            + " where id = ?",
        id);
  }

  private int activeGenerating(UUID cohort) {
    Integer active = jdbc.queryForObject(
        "select count(*) from llm.authoring_requests where course_cohort_id = ?"
            + " and status = 'GENERATING' and lease_until > now()",
        Integer.class, cohort);
    return active == null ? 0 : active;
  }

  private AuthoringRequestStore.ReadyChangeSet ready(AuthoringChangeSet changeSet) {
    UUID deployment =
        jdbc.queryForObject(
            "select model_deployment_id from llm.function_model_config where function = 'authoring'",
            UUID.class);
    return new AuthoringRequestStore.ReadyChangeSet(
        changeSet.schemaVersion(), "{}", SHA, deployment, "fake", "model");
  }

  private static AuthoringChangeSet changeSet(AuthoringRequest request) {
    return new AuthoringChangeSet(
        1, request.id(), request.courseCohortId(), request.challengeId(), "base",
        request.snapshotSha256(), "Summary",
        List.of(new AuthoringOperation(
            AuthoringOperationKind.MODIFY, "README.md", SHA, "# Hello 2")));
  }

  private AuthoringRequestStore.NewRequest newRequest(
      UUID cohort, UUID teacher, UUID challenge, String key, String payload) {
    if (!cohorts.contains(cohort)) {
      cohorts.add(cohort);
      jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
          + " on conflict do nothing", cohort, IT_ORGANIZATION);
    }
    SnapshotFile file = new SnapshotFile("README.md", "# Hello\n", SHA);
    return new AuthoringRequestStore.NewRequest(
        cohort, challenge, teacher, key, payload, "base", SHA, "Add validations",
        List.of(file), "req-1", "trace-1");
  }
}
