package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextMessage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.ModerationDecisionJdbcRepository;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.ModerationRemoderationQueueJdbcRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * H06-01/H06-04: integración real (Postgres + Flyway) de la cola de re-moderación: encolar, reclamar
 * con SKIP LOCKED, marcar DONE/FAILED, y el reemplazo de una decisión PENDING por la final con
 * {@code supersedes_id}.
 */
class ModerationRemoderationQueueIT extends AbstractIntegrationIT {

  @Autowired ModerationRemoderationQueueJdbcRepository repository;
  @Autowired ModerationDecisionJdbcRepository decisionRepository;

  @Test
  void enqueueClaimAndMarkDone() {
    String key = "it-queue-" + System.nanoTime();
    repository.enqueue(new RemoderationWorkItem(0, key, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "sos un pelotudo", List.of(new ContextMessage(-2, "alumno-2", "que onda")), 0));

    var claimed = repository.claimNext(10);
    var mine = claimed.stream().filter(w -> w.messageId().equals(key)).findFirst();
    assertThat(mine).isPresent();
    assertThat(mine.get().context()).hasSize(1);

    repository.markDone(mine.get().id());
    assertTextForgotten(mine.get().id());
  }

  /** E-7 + V61: the student's text is kept only while the job is pending, never after it ends. */
  private void assertTextForgotten(long id) {
    var row = jdbc.queryForMap(
        "SELECT candidate, context_json FROM llm.moderation_remoderation_queue WHERE id = ?", id);
    assertThat(row.get("candidate")).isEqualTo("");
    assertThat(row.get("context_json")).isNull();
  }

  @Test
  void scheduleRetryAndFailedPersist() {
    String key = "it-queue-" + System.nanoTime();
    repository.enqueue(new RemoderationWorkItem(0, key, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "cuidate a la salida", List.of(), 0));

    var claimed = repository.claimNext(10);
    var mine = claimed.stream().filter(w -> w.messageId().equals(key)).findFirst();
    assertThat(mine).isPresent();

    repository.scheduleRetry(mine.get().id(), 100);
    var afterRetry = repository.findById(mine.get().id());
    assertThat(afterRetry).isPresent();
    assertThat(afterRetry.get().attempts()).isEqualTo(1);

    repository.markFailed(mine.get().id());
    assertTextForgotten(mine.get().id());
  }

  @Test
  void pendingCountReflectsEnqueuedWork() {
    repository.enqueue(new RemoderationWorkItem(0, "it-queue-" + System.nanoTime(), new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "hola", List.of(), 0));
    assertThat(repository.pendingCount()).isGreaterThanOrEqualTo(1);
  }

  @Test
  void insertSupersedingReplacesPendingWithFinalDecision() {
    String key = "it-sup-" + System.nanoTime();
    // Primero un PENDING.
    decisionRepository.insertIfAbsent(
        ModerationDecision.pending(key, new ModerationDecision.ClassifierRun(ModerationReasonCode.ENGINE_UNAVAILABLE, "none", 1), "h", ModerationReasonCode.CONTEXTUAL_UNAVAILABLE),
        "curso-42", "student", null);

    // Luego la decisión final que lo reemplaza (append-only con supersedes_id).
    var finalDecision = ModerationDecision.block(key, new ModerationDecision.ClassifierRun(ModerationReasonCode.CONTEXTUAL_BLOCK, "omni", 40), "h", UUID.randomUUID(), "MEDIA");
    decisionRepository.insertSuperseding(key, finalDecision, "curso-42", "student", null);

    var latest = decisionRepository.findLatestByKey(key);
    assertThat(latest).isPresent();
    assertThat(latest.get().getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
  }

  /** V61: a lo sumo un trabajo PENDING por mensaje, aunque dos requests encolen la misma clave. */
  @Test
  void enqueueTwiceKeepsASinglePendingRow() {
    String key = "it-dup-" + System.nanoTime();
    var item = new RemoderationWorkItem(0, key, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "hola", List.of(), 0);

    repository.enqueue(item);
    repository.enqueue(item);

    assertThat(countFor(key)).isEqualTo(1);
  }

  /** El índice único es parcial: terminado un trabajo, el mensaje puede volver a encolarse. */
  @Test
  void aFinishedJobDoesNotBlockANewOne() {
    String key = "it-requeue-" + System.nanoTime();
    var item = new RemoderationWorkItem(0, key, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "hola", List.of(), 0);
    repository.enqueue(item);
    long firstId = repository.claimNext(100).stream().filter(w -> w.messageId().equals(key)).findFirst().orElseThrow().id();
    repository.markDone(firstId);

    repository.enqueue(item);

    assertThat(countFor(key)).isEqualTo(2);
  }

  /**
   * The attempt cap is the worker's (llm.moderation.queue.max-attempts), not the repository's: a hard-coded cap here
   * would fail a job silently (no metric) when the configured value is higher. The TTL is the backstop.
   */
  @Test
  void scheduleRetryKeepsTheJobPendingWithItsTextAndTheAttemptIsCountedByTheClaim() {
    String key = "it-cap-" + System.nanoTime();
    repository.enqueue(new RemoderationWorkItem(0, key, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "cuidate", List.of(), 0));
    long id = repository.claimNext(100).stream().filter(w -> w.messageId().equals(key)).findFirst().orElseThrow().id();

    for (int i = 0; i < 7; i++) {
      repository.scheduleRetry(id, 0);
    }

    assertThat(jdbc.queryForObject("SELECT status FROM llm.moderation_remoderation_queue WHERE id = ?", String.class, id))
        .isEqualTo("PENDING");
    assertThat(jdbc.queryForObject("SELECT attempts FROM llm.moderation_remoderation_queue WHERE id = ?", Integer.class, id))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject("SELECT candidate FROM llm.moderation_remoderation_queue WHERE id = ?", String.class, id))
        .isEqualTo("cuidate");
  }

  private long countFor(String key) {
    Long count = jdbc.queryForObject(
        "SELECT count(*) FROM llm.moderation_remoderation_queue WHERE message_id = ?", Long.class, key);
    return count == null ? 0 : count;
  }

  /** TTL: solo los PENDING más viejos que el plazo salen como vencidos; la consulta no cambia su estado. */
  @Test
  void findExpiredReturnsOldPendingJobsOnlyAndLeavesThemPending() {
    String oldKey = "it-ttl-old-" + System.nanoTime();
    String freshKey = "it-ttl-fresh-" + System.nanoTime();
    repository.enqueue(new RemoderationWorkItem(0, oldKey, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "texto viejo", List.of(), 0));
    repository.enqueue(new RemoderationWorkItem(0, freshKey, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "texto nuevo", List.of(), 0));
    jdbc.update("UPDATE llm.moderation_remoderation_queue SET enqueued_at = now() - interval '25 hours' WHERE message_id = ?", oldKey);

    var expired = repository.findExpired(java.time.Duration.ofHours(24), 1000);

    assertThat(expired).extracting(RemoderationWorkItem::messageId).contains(oldKey).doesNotContain(freshKey);
    assertThat(jdbc.queryForObject("SELECT status FROM llm.moderation_remoderation_queue WHERE message_id = ?", String.class, oldKey)).isEqualTo("PENDING");
  }

  /** Must fail if a job another worker holds under a live lease is offered for closing. */
  @Test
  void findExpiredSkipsJobsUnderALiveLease() {
    String key = "it-ttl-leased-" + System.nanoTime();
    repository.enqueue(new RemoderationWorkItem(0, key, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "texto", List.of(), 0));
    jdbc.update("UPDATE llm.moderation_remoderation_queue SET enqueued_at = now() - interval '25 hours' WHERE message_id = ?", key);
    repository.claimNext(1000);

    assertThat(repository.findExpired(java.time.Duration.ofHours(24), 1000))
        .extracting(RemoderationWorkItem::messageId).doesNotContain(key);

    jdbc.update("UPDATE llm.moderation_remoderation_queue SET next_attempt_at = now() WHERE message_id = ?", key);
    assertThat(repository.findExpired(java.time.Duration.ofHours(24), 1000))
        .extracting(RemoderationWorkItem::messageId).contains(key);
  }

  @Test
  void findExpiredHonoursTheLimitOldestFirst() {
    String older = "it-ttl-older-" + System.nanoTime();
    String newer = "it-ttl-newer-" + System.nanoTime();
    jdbc.update("UPDATE llm.moderation_remoderation_queue SET status = 'DONE' WHERE status = 'PENDING'");
    repository.enqueue(new RemoderationWorkItem(0, newer, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "b", List.of(), 0));
    repository.enqueue(new RemoderationWorkItem(0, older, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "a", List.of(), 0));
    jdbc.update("UPDATE llm.moderation_remoderation_queue SET enqueued_at = now() - interval '30 hours' WHERE message_id = ?", older);
    jdbc.update("UPDATE llm.moderation_remoderation_queue SET enqueued_at = now() - interval '26 hours' WHERE message_id = ?", newer);

    assertThat(repository.findExpired(java.time.Duration.ofHours(24), 1))
        .extracting(RemoderationWorkItem::messageId).containsExactly(older);
  }

  /** A claim counts the attempt, so a crash mid-job cannot loop forever without adding up. */
  @Test
  void claimNextCountsTheAttemptEveryTimeTheJobIsReclaimed() {
    String key = "it-claim-" + System.nanoTime();
    repository.enqueue(new RemoderationWorkItem(0, key, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "cuidate", List.of(), 0));

    var first = repository.claimNext(100).stream().filter(w -> w.messageId().equals(key)).findFirst().orElseThrow();
    jdbc.update("UPDATE llm.moderation_remoderation_queue SET next_attempt_at = now() WHERE id = ?", first.id());
    var second = repository.claimNext(100).stream().filter(w -> w.messageId().equals(key)).findFirst().orElseThrow();

    assertThat(first.attempts()).isEqualTo(1);
    assertThat(second.attempts()).isEqualTo(2);
  }

  /** A job already closed (FAILED) must stay closed: late markers from a slow worker change nothing. */
  @Test
  void aClosedJobIsNotReopenedNorRecountedByLateMarkers() {
    String key = "it-closed-" + System.nanoTime();
    repository.enqueue(new RemoderationWorkItem(0, key, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "texto", List.of(), 0));
    long id = repository.claimNext(100).stream().filter(w -> w.messageId().equals(key)).findFirst().orElseThrow().id();
    repository.markFailed(id);

    repository.markDone(id);
    repository.scheduleRetry(id, 0);

    assertThat(jdbc.queryForObject("SELECT status FROM llm.moderation_remoderation_queue WHERE id = ?", String.class, id)).isEqualTo("FAILED");
    assertThat(jdbc.queryForObject("SELECT attempts FROM llm.moderation_remoderation_queue WHERE id = ?", Integer.class, id)).isEqualTo(1);
  }
}
