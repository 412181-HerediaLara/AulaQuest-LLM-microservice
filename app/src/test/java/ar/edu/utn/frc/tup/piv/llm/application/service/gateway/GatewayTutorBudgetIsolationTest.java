package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.TUTOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort.BudgetPolicyLimits;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Regresiones de M7 al combinar políticas vigentes con permisos locales. */
class GatewayTutorBudgetIsolationTest {
  private static final UUID A = UUID.fromString("10000000-0000-4000-8000-000000000001");
  private static final UUID B = UUID.fromString("20000000-0000-4000-8000-000000000002");
  private final OrganizationScopeContext organizations = new OrganizationScopeContext();
  private final GatewayBudgetPort policies = mock(GatewayBudgetPort.class);
  private final GatewayBudget budget = new GatewayBudget(Clock.systemUTC(), organizations, policies);

  @BeforeEach
  void defaultPolicy() {
    when(policies.currentLimits(TUTOR)).thenReturn(Optional.of(limits(1, 1000, "10")));
  }

  @Test
  void aCompletedCallDoesNotConsumeTheOtherOrganizationSlot() {
    in(A, () -> budget.record(TUTOR, BigDecimal.ONE, 30));

    in(A, () -> assertThatThrownBy(() -> budget.admit(TUTOR))
        .isInstanceOf(BudgetExceededException.class));
    in(B, () -> {
      try (var permit = budget.admit(TUTOR)) {
        assertThat(budget.snapshot(TUTOR).calls()).isZero();
      }
    });
  }

  @Test
  void inFlightCallsAreIsolatedBeforeEitherProviderReturns() {
    GatewayBudget.Permit first = in(A, () -> budget.admit(TUTOR));
    try (first) {
      in(A, () -> assertThatThrownBy(() -> budget.admit(TUTOR))
          .isInstanceOf(BudgetExceededException.class));
      in(B, () -> {
        try (var second = budget.admit(TUTOR)) {
          assertThat(budget.snapshot(TUTOR).calls()).isZero();
        }
      });
    }
    in(A, () -> assertThatCode(() -> budget.admit(TUTOR).close()).doesNotThrowAnyException());
  }

  @Test
  void closingAPermitAfterScopeRestorationReleasesItsOriginalOrganization() {
    GatewayBudget.Permit first = in(A, () -> budget.admit(TUTOR));
    in(B, first::close);

    in(A, () -> {
      try (var replacement = budget.admit(TUTOR)) {
        assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
      }
    });
    in(B, () -> assertThatCode(() -> budget.admit(TUTOR).close()).doesNotThrowAnyException());
  }

  @Test
  void aDoubleCloseDoesNotCreateAnExtraSlot() {
    GatewayBudget.Permit first = in(A, () -> budget.admit(TUTOR));
    first.close();
    first.close();

    in(A, () -> {
      try (var replacement = budget.admit(TUTOR)) {
        assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
      }
    });
  }

  @Test
  void tokensFromOneOrganizationDoNotCloseTheOtherOrganization() {
    when(policies.currentLimits(TUTOR)).thenReturn(Optional.of(limits(20, 40, "10")));
    in(A, () -> budget.record(TUTOR, BigDecimal.ZERO, 40));

    in(A, () -> assertThatThrownBy(() -> budget.admit(TUTOR))
        .isInstanceOf(BudgetExceededException.class));
    in(B, () -> assertThatCode(() -> budget.admit(TUTOR).close()).doesNotThrowAnyException());
  }

  @Test
  void costFromOneOrganizationDoesNotCloseTheOtherOrganization() {
    when(policies.currentLimits(TUTOR)).thenReturn(Optional.of(limits(20, 1000, "0.000001")));
    in(A, () -> budget.record(TUTOR, new BigDecimal("0.000001"), 1));

    in(A, () -> assertThatThrownBy(() -> budget.admit(TUTOR))
        .isInstanceOf(BudgetExceededException.class));
    in(B, () -> assertThat(budget.snapshot(TUTOR).costUsd()).isEqualByComparingTo("0"));
  }

  @Test
  void restoringBothOrganizationsRetainsTheirIndependentCallCounts() {
    budget.restore(List.of(
        new AiDailyUsage(TUTOR, 1, new BigDecimal("0.1"), 10, A),
        new AiDailyUsage(TUTOR, 0, BigDecimal.ZERO, 0, B)));

    in(A, () -> assertThat(budget.snapshot(TUTOR).calls()).isEqualTo(1));
    in(B, () -> assertThat(budget.snapshot(TUTOR).calls()).isZero());
    in(A, () -> assertThatThrownBy(() -> budget.admit(TUTOR))
        .isInstanceOf(BudgetExceededException.class));
    in(B, () -> budget.admit(TUTOR).close());
  }

  @Test
  void restoringTokensUsesTheOrganizationPersistedInEachRow() {
    when(policies.currentLimits(TUTOR)).thenReturn(Optional.of(limits(20, 50, "10")));
    budget.restore(List.of(
        new AiDailyUsage(TUTOR, 1, BigDecimal.ZERO, 50, A),
        new AiDailyUsage(TUTOR, 1, BigDecimal.ZERO, 49, B)));

    in(A, () -> assertThatThrownBy(() -> budget.admit(TUTOR))
        .isInstanceOf(BudgetExceededException.class));
    in(B, () -> {
      try (var permit = budget.admit(TUTOR)) {
        budget.record(TUTOR, BigDecimal.ZERO, 1);
      }
      assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
    });
  }

  @Test
  void restoringUnattributedUsageDoesNotChargeAResolvedOrganization() {
    budget.restore(List.of(new AiDailyUsage(TUTOR, 1, BigDecimal.ONE, 1000)));

    assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
    in(A, () -> {
      assertThat(budget.snapshot(TUTOR).calls()).isZero();
      budget.admit(TUTOR).close();
    });
  }

  @Test
  void replacingPersistedUsageDoesNotCarryTokensFromAnOldSnapshot() {
    when(policies.currentLimits(TUTOR)).thenReturn(Optional.of(limits(20, 50, "10")));
    budget.restore(List.of(new AiDailyUsage(TUTOR, 1, BigDecimal.ZERO, 50, A)));
    budget.restore(List.of(new AiDailyUsage(TUTOR, 1, BigDecimal.ZERO, 5, A)));

    in(A, () -> assertThatCode(() -> budget.admit(TUTOR).close()).doesNotThrowAnyException());
  }

  @Test
  void restoringUsageDoesNotDropAnAlreadyOpenPermit() {
    GatewayBudget.Permit first = in(A, () -> budget.admit(TUTOR));
    try (first) {
      budget.restore(List.of(new AiDailyUsage(TUTOR, 0, BigDecimal.ZERO, 0, A)));

      in(A, () -> assertThatThrownBy(() -> budget.admit(TUTOR))
          .isInstanceOf(BudgetExceededException.class));
    }
    in(A, () -> budget.admit(TUTOR).close());
  }

  @Test
  void twoAdministratorsCanConfigureDifferentTutorLimits() {
    Map<UUID, BudgetPolicyLimits> configured = Map.of(A, limits(0, 1000, "10"), B, limits(2, 1000, "10"));
    when(policies.currentLimits(TUTOR)).thenAnswer(call ->
        Optional.of(configured.get(organizations.requireOrganizationId())));

    in(A, () -> assertThat(budget.snapshot(TUTOR).limit().maxCalls()).isZero());
    in(B, () -> assertThat(budget.snapshot(TUTOR).limit().maxCalls()).isEqualTo(2));
    in(A, () -> assertThatThrownBy(() -> budget.admit(TUTOR))
        .isInstanceOf(BudgetExceededException.class));
    in(B, () -> budget.admit(TUTOR).close());
  }

  @Test
  void aPolicyLookupFailureDoesNotKeepTheLastSlotReserved() {
    when(policies.currentLimits(TUTOR)).thenThrow(new IllegalStateException("dependency unavailable"));
    in(A, () -> assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(IllegalStateException.class));

    doReturn(Optional.of(limits(1, 1000, "10"))).when(policies).currentLimits(TUTOR);
    in(A, () -> budget.admit(TUTOR).close());
  }

  @Test
  void theLastSlotIsAtomicAcrossConcurrentRequestsInTheSameInstance() throws Exception {
    when(policies.currentLimits(TUTOR)).thenReturn(Optional.of(limits(4, 1000, "10")));
    try (var executor = Executors.newFixedThreadPool(8)) {
      var jobs = java.util.stream.IntStream.range(0, 16)
          .mapToObj(index -> (Callable<GatewayBudget.Permit>) () -> in(A, () -> {
            try {
              return budget.admit(TUTOR);
            } catch (BudgetExceededException exhausted) {
              return null;
            }
          })).toList();
      var results = executor.invokeAll(jobs);
      var admitted = new java.util.ArrayList<GatewayBudget.Permit>();
      for (var result : results) {
        var permit = result.get(5, TimeUnit.SECONDS);
        if (permit != null) {
          admitted.add(permit);
        }
      }
      try {
        assertThat(admitted).hasSize(4);
        in(B, () -> budget.admit(TUTOR).close());
      } finally {
        admitted.forEach(GatewayBudget.Permit::close);
      }
    }
    in(A, () -> budget.admit(TUTOR).close());
  }

  private BudgetPolicyLimits limits(long calls, long tokens, String cost) {
    return new BudgetPolicyLimits(calls, tokens, new BigDecimal(cost));
  }

  private void in(UUID organization, Runnable body) {
    try (var binding = organizations.bindOrganization(organization)) {
      body.run();
    }
  }

  private <T> T in(UUID organization, java.util.function.Supplier<T> body) {
    try (var binding = organizations.bindOrganization(organization)) {
      return body.get();
    }
  }
}
