package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.EconomicContractUpgradeRequired;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class CreditEconomyExceptionAdviceTest {
  @Test
  void conflictPreservesCorrelationWithoutExposingSources() {
    var request = new MockHttpServletRequest();
    request.addHeader("X-Request-Id", "request-123");
    request.addHeader("traceparent", "00-11111111111111111111111111111111-1111111111111111-01");
    var problem = new ApiExceptionHandler().economicContractUpgrade(new EconomicContractUpgradeRequired(), request);
    assertThat(problem.getStatus()).isEqualTo(409);
    assertThat(problem.getProperties()).containsEntry("code", "economic_contract_upgrade_required")
        .containsEntry("request_id", "request-123")
        .containsEntry("traceparent", "00-11111111111111111111111111111111-1111111111111111-01");
    assertThat(problem.getDetail()).doesNotContain("credential", "fingerprint", "secret");
  }
}
