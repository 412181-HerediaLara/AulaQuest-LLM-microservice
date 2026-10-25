package ar.edu.utn.frc.tup.piv.llm.application.inference;

import static ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceTestDoubles.KEY;
import static ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceTestDoubles.PAYLOAD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InvalidInferenceTransition;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El servicio del endpoint: costo estimado, despertar lo que espera y
 * cancelación idempotente. */
class PracticalInferenceServiceTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final InferenceTestDoubles.Operations operations = new InferenceTestDoubles.Operations();
  private final InferenceTestDoubles.Budget budget = new InferenceTestDoubles.Budget();
  private final InferenceTestDoubles.Model model = new InferenceTestDoubles.Model();
  private final CancelInference cancel = new CancelInference(operations, budget);
  private final PracticalInferenceService service = new PracticalInferenceService(
      new AcceptInference(operations, id -> CourseAiMode.AI_ENABLED, budget, mapper, model), cancel, operations, model);

  @Test
  void theReservationUsesTheModelEstimateAndAWaitingRepeatIsWoken() {
    model.estimate = new BigDecimal("0.07");
    var first = service.submit(KEY, "h", true, PAYLOAD);

    assertThat(first.created()).isTrue();
    assertThat(budget.held.get(KEY)).isEqualByComparingTo("0.07");
    assertThat(first.view().operation().payload().estimatedUsd()).isEqualByComparingTo("0.07");
    assertThat(first.view().timeline()).isNotNull();

    operations.rows.put(KEY, first.view().operation().waiting(InferenceOperation.WaitReason.BUDGET_EXHAUSTED));
    var again = service.submit(KEY, "h", true, PAYLOAD);

    assertThat(again.created()).isFalse();
    assertThat(operations.woken).containsExactly(KEY);
  }

  @Test
  void cancellingTwiceReturnsTheSameStateAndADispatchedOneCannotBeCancelled() {
    service.submit(KEY, "h", true, PAYLOAD);

    assertThat(service.cancel(KEY).orElseThrow().operation().status()).isEqualTo(InferenceStatus.CANCELLED);
    assertThat(service.cancel(KEY).orElseThrow().operation().status()).isEqualTo(InferenceStatus.CANCELLED);
    assertThat(service.find(KEY)).isPresent();

    var other = new InferenceKey("practical-challenge-service", UUID.randomUUID(), UUID.randomUUID());
    assertThat(service.cancel(other)).isEmpty();
    operations.rows.put(other, InferenceOperation.accepted(other, "h", PAYLOAD).dispatched());
    assertThatThrownBy(() -> service.cancel(other)).isInstanceOf(InvalidInferenceTransition.class);
  }
}
