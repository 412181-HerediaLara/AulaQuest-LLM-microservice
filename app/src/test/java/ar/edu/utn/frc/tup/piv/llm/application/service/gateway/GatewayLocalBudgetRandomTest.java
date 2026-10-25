package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderKeys;
import java.math.BigDecimal;
import java.util.Random;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;

/** R02: cualquier grafía de la clave en proceso sigue exenta del presupuesto.
 * La semilla es el número de repetición, así que la corrida es reproducible. */
class GatewayLocalBudgetRandomTest {

  private final GatewayBudget budget = new GatewayBudget();

  @BeforeEach
  void exhaustEmbeddingBudget() {
    budget.setLimit(ModelFunction.EMBEDDING, new GatewayBudget.Limit(0, BigDecimal.ZERO));
  }

  @RepeatedTest(20)
  void anySpellingOfTheInProcessKeyStaysExempt(RepetitionInfo repetition) {
    Random random = new Random(repetition.getCurrentRepetition());
    String provider = randomSpelling(random);

    LocalProviderCall.with(provider, () -> {
      assertThatCode(() -> budget.check(ModelFunction.EMBEDDING)).doesNotThrowAnyException();
      budget.record(ModelFunction.EMBEDDING, BigDecimal.ONE);
      return null;
    });

    assertThat(budget.snapshot(ModelFunction.EMBEDDING).calls()).isZero();
  }

  /** @param random fuente determinista de case y espacios
   * @return la clave canónica con otra grafía */
  private static String randomSpelling(Random random) {
    StringBuilder spelling = new StringBuilder(" ".repeat(random.nextInt(3)));
    for (char character : ProviderKeys.ONNX_LOCAL.toCharArray()) {
      spelling.append(random.nextBoolean() ? Character.toUpperCase(character) : character);
    }
    return spelling.append(" ".repeat(random.nextInt(3))).toString();
  }
}
