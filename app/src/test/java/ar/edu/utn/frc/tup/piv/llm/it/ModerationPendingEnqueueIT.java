package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationCandidateDecisionService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.ModerationRemoderationQueueJdbcRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * H06-03: integración real — ante caída del clasificador, el caso de uso persiste {@code PENDING}
 * y encola el candidato para re-moderar (en la misma transacción).
 */
class ModerationPendingEnqueueIT extends AbstractIntegrationIT {

  @Autowired ModerationCandidateDecisionService service;
  @Autowired ModerationRemoderationQueueJdbcRepository queue;

  @Test
  void pendingDegradationPersistsAndEnqueues() {
    String key = "it-pending-" + System.nanoTime();
    var command = new ModerationDecisionCommand(key, "curso-42", new ModerationDecisionCommand.Sender("student", null), "dejá de molestar", Map.of(), List.of());

    var decision = service.decideCandidate(command);

    assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);

    // El candidato quedó encolado para re-moderar cuando el proveedor vuelva.
    var claimed = queue.claimNext(100);
    assertThat(claimed).anySatisfy(w -> assertThat(w.messageId()).isEqualTo(key));
  }

  /** MOD-H14: sin proveedor, una posible autolesión queda PENDING y entra a la cola con prioridad 1. */
  @Test
  void possibleSelfHarmIsPendingAndQueuedWithPriority() {
    String key = "it-self-harm-" + System.nanoTime();
    var command = new ModerationDecisionCommand(key, "curso-42", new ModerationDecisionCommand.Sender("student", null), "me quiero matar", Map.of(), List.of());

    var decision = service.decideCandidate(command);

    assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
    assertThat(jdbc.queryForObject(
        "SELECT priority FROM llm.moderation_remoderation_queue WHERE message_id = ?", Integer.class, key))
        .isEqualTo(1);
  }
}
