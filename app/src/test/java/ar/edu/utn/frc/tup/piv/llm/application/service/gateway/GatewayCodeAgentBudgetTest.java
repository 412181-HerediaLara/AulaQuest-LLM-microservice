package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.CODE_AGENT;
import static ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.TUTOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort.BudgetPolicyLimits;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The code agent has its own quota, concurrency slot and token counter, apart from the Tutor. */
class GatewayCodeAgentBudgetTest {
  private static final UUID A = UUID.fromString("10000000-0000-4000-8000-000000000001");
  private static final UUID B = UUID.fromString("20000000-0000-4000-8000-000000000002");
  private final OrganizationScopeContext organizations = new OrganizationScopeContext();
  private final GatewayBudgetPort policies = mock(GatewayBudgetPort.class);
  private final GatewayBudget budget = new GatewayBudget(Clock.systemUTC(), organizations, policies);

  @BeforeEach
  void policiesWithOneSlot() {
    when(policies.currentLimits(any())).thenReturn(Optional.of(limits(1, 1000)));
  }

  @Test
  void theDefaultLimitMatchesTheTutorAndHasItsOwnSnapshot() {
    var plain = new GatewayBudget();

    assertThat(plain.snapshot(CODE_AGENT).limit())
        .isEqualTo(new GatewayBudget.Limit(5000, BigDecimal.valueOf(10)))
        .isEqualTo(plain.snapshot(TUTOR).limit());
    plain.record(CODE_AGENT, BigDecimal.ONE);
    assertThat(plain.snapshot(CODE_AGENT).calls()).isEqualTo(1);
    assertThat(plain.snapshot(TUTOR).calls()).isZero();
  }

  @Test
  void theSnapshotUsesTheCodeAgentPolicy() {
    when(policies.currentLimits(CODE_AGENT)).thenReturn(Optional.of(limits(7, 1000)));

    in(A, () -> assertThat(budget.snapshot(CODE_AGENT).limit().maxCalls()).isEqualTo(7));
  }

  @Test
  void aTakenTutorSlotStillAdmitsTheCodeAgentAndViceversa() {
    in(A, () -> {
      try (var tutor = budget.admit(TUTOR)) {
        assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
        try (var code = budget.admit(CODE_AGENT)) {
          assertThatThrownBy(() -> budget.admit(CODE_AGENT)).isInstanceOf(BudgetExceededException.class);
        }
      }
      try (var code = budget.admit(CODE_AGENT)) {
        budget.admit(TUTOR).close();
      }
    });
  }

  @Test
  void tokensOfTheCodeAgentOnlyExhaustTheCodeAgent() {
    when(policies.currentLimits(any())).thenReturn(Optional.of(limits(20, 40)));
    in(A, () -> {
      budget.record(CODE_AGENT, BigDecimal.ZERO, 40);

      assertThatThrownBy(() -> budget.admit(CODE_AGENT)).isInstanceOf(BudgetExceededException.class);
      budget.admit(TUTOR).close();
    });
  }

  @Test
  void restoreKeepsTheTokensOfEachFunctionApart() {
    when(policies.currentLimits(any())).thenReturn(Optional.of(limits(20, 50)));
    budget.restore(List.of(
        new AiDailyUsage(CODE_AGENT, 1, BigDecimal.ZERO, 50, A),
        new AiDailyUsage(TUTOR, 1, BigDecimal.ZERO, 10, A)));

    in(A, () -> {
      assertThatThrownBy(() -> budget.admit(CODE_AGENT)).isInstanceOf(BudgetExceededException.class);
      budget.admit(TUTOR).close();
    });
  }

  @Test
  void organizationsAreIsolated() {
    in(A, () -> {
      try (var code = budget.admit(CODE_AGENT)) {
        assertThatThrownBy(() -> budget.admit(CODE_AGENT)).isInstanceOf(BudgetExceededException.class);
        in(B, () -> budget.admit(CODE_AGENT).close());
      }
    });
  }

  @Test
  void functionsOutsideTheTutorProfileKeepGettingNoPermit() {
    assertThat(budget.admit(ModelFunction.AGENT)).isSameAs(GatewayBudget.Permit.NOOP);
  }

  private static BudgetPolicyLimits limits(long calls, long tokens) {
    return new BudgetPolicyLimits(calls, tokens, new BigDecimal("10"));
  }

  private void in(UUID organization, Runnable body) {
    try (var binding = organizations.bindOrganization(organization)) {
      body.run();
    }
  }

  private <T> T in(UUID organization, Supplier<T> body) {
    try (var binding = organizations.bindOrganization(organization)) {
      return body.get();
    }
  }
}
