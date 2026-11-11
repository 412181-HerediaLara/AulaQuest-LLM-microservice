package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import org.junit.jupiter.api.Test;

class RoutingAuditTrailFunctionTest {
  private static final CallerIdentity ACTOR = new CallerIdentity("svc", null, "req", "trace", false);

  @Test
  void theAuditSummaryCarriesTheFunctionOfTheTrail() {
    assertThat(new RoutingAuditTrail(ModelFunction.CODE_AGENT).finish(ACTOR).summary().function())
        .isEqualTo(ModelFunction.CODE_AGENT);
    assertThat(new RoutingAuditTrail().finish(ACTOR).summary().function()).isEqualTo(ModelFunction.TUTOR);
  }
}
