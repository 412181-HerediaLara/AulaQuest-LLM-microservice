package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** EP-09: el proveedor en proceso no consume el tope diario ni con el
 * presupuesto ya agotado, sin importar el case o los espacios de su clave. */
class GatewayBudgetLocalProviderTest {

  private final GatewayBudget budget = new GatewayBudget();

  @BeforeEach
  void exhaustEmbeddingBudget() {
    budget.setLimit(ModelFunction.EMBEDDING, new GatewayBudget.Limit(0, BigDecimal.ZERO));
  }

  @ParameterizedTest
  @ValueSource(strings = {"onnx-local", "ONNX-LOCAL", "Onnx-Local", " onnx-local "})
  void anInProcessCallIsNeitherCheckedNorRecorded(String provider) {
    LocalProviderCall.with(provider, () -> {
      assertThatCode(() -> budget.check(ModelFunction.EMBEDDING)).doesNotThrowAnyException();
      budget.record(ModelFunction.EMBEDDING, BigDecimal.ONE);
      return null;
    });

    assertThat(budget.snapshot(ModelFunction.EMBEDDING).calls()).isZero();
    assertThat(budget.snapshot(ModelFunction.EMBEDDING).costUsd()).isEqualByComparingTo("0");
  }

  @Test
  void anExternalCallStillFailsWhenTheBudgetIsExhausted() {
    LocalProviderCall.with("openai", () -> {
      assertThatThrownBy(() -> budget.check(ModelFunction.EMBEDDING))
          .isInstanceOf(BudgetExceededException.class);
      budget.record(ModelFunction.EMBEDDING, BigDecimal.ONE);
      return null;
    });

    assertThat(budget.snapshot(ModelFunction.EMBEDDING).calls()).isEqualTo(1);
  }

  @Test
  void aProviderKeyThatOnlyLooksLocalIsCharged() {
    LocalProviderCall.with("onnx-local-2", () -> {
      assertThatThrownBy(() -> budget.check(ModelFunction.EMBEDDING))
          .isInstanceOf(BudgetExceededException.class);
      return null;
    });
  }
}
