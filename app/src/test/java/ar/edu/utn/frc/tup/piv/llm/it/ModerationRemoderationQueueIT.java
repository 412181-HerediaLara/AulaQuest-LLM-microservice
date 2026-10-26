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
  void scheduleRetryOnlyCountsTheAttemptAndKeepsTheJobPendingWithItsText() {
    String key = "it-cap-" + System.nanoTime();
    repository.enqueue(new RemoderationWorkItem(0, key, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "cuidate", List.of(), 0));
    long id = repository.claimNext(100).stream().filter(w -> w.messageId().equals(key)).findFirst().orElseThrow().id();

    for (int i = 0; i < 6; i++) {
      repository.scheduleRetry(id, 0);
      repository.claimNext(100).stream().filter(w -> w.messageId().equals(key)).findFirst().orElseThrow();
    }

    assertThat(jdbc.queryForObject("SELECT status FROM llm.moderation_remoderation_queue WHERE id = ?", String.class, id))
        .isEqualTo("PENDING");
    assertThat(jdbc.queryForObject("SELECT attempts FROM llm.moderation_remoderation_queue WHERE id = ?", Integer.class, id))
        .isEqualTo(7);
    assertThat(jdbc.queryForObject("SELECT candidate FROM llm.moderation_remoderation_queue WHERE id = ?", String.class, id))
        .isEqualTo("cuidate");
  }

  /** MOD-H14: la posible autolesión (prioridad 1) se re-modera antes que lo encolado antes con prioridad 0. */
  @Test
  void claimsHigherPriorityFirst() {
    drainDueJobs();
    String normal = "it-prio-normal-" + System.nanoTime();
    String urgent = "it-prio-urgent-" + System.nanoTime();
    repository.enqueue(new RemoderationWorkItem(0, normal, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "hola", List.of(), 0));
    repository.enqueue(new RemoderationWorkItem(0, urgent, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "me quiero matar", List.of(), 0), 1);

    assertThat(repository.claimNext(1)).extracting(RemoderationWorkItem::messageId).containsExactly(urgent);
  }

  /** MOD-H14: a igual prioridad se mantiene el orden de llegada (lo más viejo primero). */
  @Test
  void samePriorityKeepsArrivalOrder() {
    drainDueJobs();
    String first = "it-prio-first-" + System.nanoTime();
    String second = "it-prio-second-" + System.nanoTime();
    repository.enqueue(new RemoderationWorkItem(0, first, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "hola", List.of(), 0));
    repository.enqueue(new RemoderationWorkItem(0, second, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "chau", List.of(), 0));

    assertThat(repository.claimNext(1)).extracting(RemoderationWorkItem::messageId).containsExactly(first);
  }

  /**
   * MOD-H14 (revisión #229): con igual prioridad y el mismo enqueued_at, el id desempata. La fila del id
   * menor se reescribe para que quede después en el heap: sin desempate, Postgres la devolvería segunda.
   */
  @Test
  void sameArrivalIsBrokenByIdNotByStorageOrder() {
    drainDueJobs();
    String first = "it-tie-first-" + System.nanoTime();
    String second = "it-tie-second-" + System.nanoTime();
    repository.enqueue(new RemoderationWorkItem(0, first, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "hola", List.of(), 0));
    repository.enqueue(new RemoderationWorkItem(0, second, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "chau", List.of(), 0));
    jdbc.update("UPDATE llm.moderation_remoderation_queue SET enqueued_at = '2020-01-01T00:00:00Z' WHERE message_id IN (?, ?)",
        first, second);
    jdbc.update("UPDATE llm.moderation_remoderation_queue SET id = (SELECT min(id) - 1000 FROM llm.moderation_remoderation_queue)"
        + " WHERE message_id = ?", second);

    assertThat(repository.claimNext(1)).extracting(RemoderationWorkItem::messageId).containsExactly(second);
  }

  /** Reclama lo que dejaron otros tests: queda con lease y deja de estar vencido. */
  private void drainDueJobs() {
    repository.claimNext(10_000);
  }

  private long countFor(String key) {
    Long count = jdbc.queryForObject(
        "SELECT count(*) FROM llm.moderation_remoderation_queue WHERE message_id = ?", Long.class, key);
    return count == null ? 0 : count;
  }

  /** TTL: un trabajo PENDING más viejo que el plazo pasa a FAILED y olvida el texto (E-7). */
  @Test
  void expireFailsOldPendingJobsOnly() {
    String oldKey = "it-ttl-old-" + System.nanoTime();
    String freshKey = "it-ttl-fresh-" + System.nanoTime();
    repository.enqueue(new RemoderationWorkItem(0, oldKey, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "texto viejo", List.of(), 0));
    repository.enqueue(new RemoderationWorkItem(0, freshKey, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "texto nuevo", List.of(), 0));
    jdbc.update("UPDATE llm.moderation_remoderation_queue SET enqueued_at = now() - interval '25 hours' WHERE message_id = ?", oldKey);

    List<String> expired = repository.findExpired(java.time.Duration.ofHours(24));

    assertThat(expired).contains(oldKey).doesNotContain(freshKey);
    assertThat(repository.expire(oldKey, java.time.Duration.ofHours(24))).isTrue();
    assertThat(repository.expire(freshKey, java.time.Duration.ofHours(24))).isFalse();
    assertThat(repository.expire(oldKey, java.time.Duration.ofHours(24))).as("already closed").isFalse();
    assertThat(jdbc.queryForObject("SELECT status FROM llm.moderation_remoderation_queue WHERE message_id = ?", String.class, oldKey)).isEqualTo("FAILED");
    assertThat(jdbc.queryForObject("SELECT candidate FROM llm.moderation_remoderation_queue WHERE message_id = ?", String.class, oldKey)).isEmpty();
    assertThat(jdbc.queryForObject("SELECT status FROM llm.moderation_remoderation_queue WHERE message_id = ?", String.class, freshKey)).isEqualTo("PENDING");
  }

  @Test
  void schedulingTheSameRetryNeverCountsAnotherClaim() {
    String key = "it-retry-count-" + System.nanoTime();
    repository.enqueue(new RemoderationWorkItem(0, key,
        new RemoderationWorkItem.Origin("curso-42", "sender"), "candidate", List.of(), 0));
    long id = repository.claimNext(100).stream().filter(w -> w.messageId().equals(key)).findFirst().orElseThrow().id();
    for (int repeat = 0; repeat < 7; repeat++) {
      repository.scheduleRetry(id, 0);
    }
    assertThat(jdbc.queryForObject("SELECT attempts FROM llm.moderation_remoderation_queue WHERE id = ?",
        Integer.class, id)).isEqualTo(1);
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
