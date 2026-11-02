package ar.edu.utn.frc.tup.piv.llm.application.service.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PlatformAiUsagePort;
import org.junit.jupiter.api.Test;

/** Tope mensual de pedidos con IA de la plataforma y valores por defecto de su configuración. */
class PlatformAiBudgetTest {
  private final PlatformAiUsagePort usage = mock(PlatformAiUsagePort.class);
  private final PlatformAiProperties properties = new PlatformAiProperties();
  private final PlatformAiBudget budget = new PlatformAiBudget(properties, usage);

  @Test
  void theDefaultsAreOffWithFiftyJobsAMonth() {
    assertThat(properties.isEnabled()).isFalse();
    assertThat(properties.getMonthlyJobLimit()).isEqualTo(50);
  }

  @Test
  void belowTheLimitThereIsRoom() {
    properties.setMonthlyJobLimit(3);
    when(usage.jobsThisMonth()).thenReturn(2);

    assertThatCode(budget::requireRoom).doesNotThrowAnyException();
  }

  @Test
  void atTheLimitItIs429WithTheLimitInTheDetails() {
    properties.setMonthlyJobLimit(3);
    when(usage.jobsThisMonth()).thenReturn(3);

    assertThatThrownBy(budget::requireRoom).isInstanceOfSatisfying(CodedException.class, e -> {
      assertThat(e.code()).isEqualTo(CatalogCodes.LLM_PLATFORM_BUDGET_EXCEEDED);
      assertThat(e.httpStatus()).isEqualTo(429);
    });
  }
}
