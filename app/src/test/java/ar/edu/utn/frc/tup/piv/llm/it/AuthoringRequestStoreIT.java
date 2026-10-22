package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringRequestStore;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringChangeSet;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringOperationKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Persistencia real de la cola de autoría y del ChangeSet. */
class AuthoringRequestStoreIT extends AbstractIntegrationIT {
  private static final String SHA = "0".repeat(64);

  @Autowired
  private AuthoringRequestStore store;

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
  void claimsAtMostThreeConcurrentJobsPerCohortAndDoesNotBlockAnotherCohort() {
    UUID cohort = UUID.randomUUID();
    UUID teacher = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    for (int i = 0; i < 4; i++) {
      store.saveIfAbsent(newRequest(cohort, teacher, challenge, "key-" + i, "payload-" + i));
    }
    UUID otherCohort = UUID.randomUUID();
    store.saveIfAbsent(newRequest(otherCohort, teacher, challenge, "other", "payload"));

    assertThat(store.claimNext(Duration.ofMinutes(1), 3)).isPresent();
    assertThat(store.claimNext(Duration.ofMinutes(1), 3)).isPresent();
    assertThat(store.claimNext(Duration.ofMinutes(1), 3)).isPresent();
    var other = store.claimNext(Duration.ofMinutes(1), 3);
    assertThat(other).isPresent();
    assertThat(other.orElseThrow().courseCohortId()).isEqualTo(otherCohort);
  }

  @Test
  void anExpiredLeaseIsRecoveredAndCountsANewAttempt() {
    UUID cohort = UUID.randomUUID();
    UUID teacher = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    var saved = store.saveIfAbsent(newRequest(cohort, teacher, challenge, "lease", "payload"));
    var first = store.claimNext(Duration.ofSeconds(30), 3).orElseThrow();
    jdbc.update("update llm.authoring_requests set lease_until = now() - interval '1 second'"
        + " where id = ?", first.id());

    var second = store.claimNext(Duration.ofSeconds(30), 3).orElseThrow();

    assertThat(second.id()).isEqualTo(saved.request().id());
    assertThat(second.attempts()).isEqualTo(2);
  }

  @Test
  void readyStoresExactlyOneValidatedChangeSetPerRequest() {
    UUID cohort = UUID.randomUUID();
    UUID teacher = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    var saved = store.saveIfAbsent(newRequest(cohort, teacher, challenge, "ready", "payload"));
    var claimed = store.claimNext(Duration.ofMinutes(1), 3).orElseThrow();
    UUID requestId = saved.request().id();
    AuthoringChangeSet changeSet =
        new AuthoringChangeSet(
            1, requestId, cohort, challenge, "base", requestId.toString(), "Resumen",
            List.of(new AuthoringOperation(
                AuthoringOperationKind.MODIFY, "README.md", SHA, "# Hola 2")));

    assertThat(store.markReady(
        requestId, claimed.attempts(), changeSet, "{}", SHA, UUID.randomUUID(), "fake", "model"))
        .isTrue();
    assertThat(store.markReady(
        requestId, claimed.attempts(), changeSet, "{}", SHA, UUID.randomUUID(), "fake", "model"))
        .isFalse();
    assertThat(store.findChangeSet(requestId)).isPresent();
  }

  private AuthoringRequestStore.NewRequest newRequest(
      UUID cohort, UUID teacher, UUID challenge, String key, String payload) {
    SnapshotFile file = new SnapshotFile("README.md", "# Hola\n", SHA);
    return new AuthoringRequestStore.NewRequest(
        cohort, challenge, teacher, key, payload, "base", SHA, "Agregá validaciones",
        List.of(file), "req-1", "trace-1");
  }
}
