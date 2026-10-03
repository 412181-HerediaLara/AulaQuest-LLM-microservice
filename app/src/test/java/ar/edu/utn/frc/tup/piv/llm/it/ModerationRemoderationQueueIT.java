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

  /** E-7 + V45: the student's text is kept only while the job is pending, never after it ends. */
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
}