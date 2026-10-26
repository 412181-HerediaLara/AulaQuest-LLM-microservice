package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostSession;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Institutional moderation never inherits a caller's student payer. */
class ModerationExecutionContextTest {
  @Test
  void capturedRequestSurvivesExecutionAndRestoresTheCaller() {
    var payer = mock(ProviderCostSession.class);
    MDC.put("requestId", "original");
    var task = ModerationExecutionContext.capture(() -> {
      assertThat(MDC.get("requestId")).isEqualTo("original");
      assertThat(AiCallScope.current().domain()).isEqualTo(AiCallDomain.MODERATION);
      assertThat(ProviderCostScope.current()).isNull();
      return "done";
    });
    MDC.put("requestId", "executor");
    try {
      ProviderCostScope.with(payer, () -> {
        assertThat(task.get()).isEqualTo("done");
        assertThat(ProviderCostScope.current()).isSameAs(payer);
        assertThat(MDC.get("requestId")).isEqualTo("executor");
        return null;
      });
    } finally {
      MDC.clear();
    }
  }
}
