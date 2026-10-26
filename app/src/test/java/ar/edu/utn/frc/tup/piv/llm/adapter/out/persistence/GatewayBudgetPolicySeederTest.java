package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.boot.ApplicationArguments;

class GatewayBudgetPolicySeederTest {
  @Test
  void seedsConfiguredEvaluatorPolicyAtStartup() throws Exception {
    GatewayBudgetRepository repository = mock(GatewayBudgetRepository.class);
    GatewayBudgetPolicySeeder seeder = new GatewayBudgetPolicySeeder(repository, 1000L,
        2_000_000L, new BigDecimal("20.00"));

    seeder.run(mock(ApplicationArguments.class));

    verify(repository).seedPolicy("EVALUATOR", 1000L, 2_000_000L, new BigDecimal("20.00"));
  }
}
