package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class GatewayBudgetRepositoryCodeAgentTest {
  private final GatewayBudgetRepository repository = new GatewayBudgetRepository(mock(JdbcTemplate.class),
      TestOrganization.scope(),
      new GatewayBudgetRepository.DefaultPolicy(1000L, 2_000_000L, new BigDecimal("20.00")),
      Clock.fixed(Instant.parse("2026-11-11T12:00:00Z"), ZoneOffset.UTC));

  private static GatewayBudgetPort.BudgetPolicyChange change(String function) {
    return new GatewayBudgetPort.BudgetPolicyChange(function,
        new GatewayBudgetPort.BudgetPolicyLimits(10, 100, BigDecimal.ONE),
        new GatewayBudgetPort.BudgetPolicyChangeAudit(UUID.randomUUID(), "ajuste"),
        new GatewayBudgetPort.BudgetPolicyTrace("req", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"));
  }

  @Test
  void theCodeAgentPolicyIsAcceptedAndVersioned() {
    var saved = repository.savePolicy(change("CODE_AGENT"));

    assertThat(saved.functionKey()).isEqualTo("CODE_AGENT");
  }

  @Test
  void theCourseAgentPolicyIsStillRejected() {
    assertThatThrownBy(() -> repository.savePolicy(change("AGENT")))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
