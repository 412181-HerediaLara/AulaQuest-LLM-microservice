package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditEconomyModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.IndividualBudgetService;
import ar.edu.utn.frc.tup.piv.llm.configuration.CreditBalanceSettings;
import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.StudentBudgetRejected;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class IndividualBudgetInvocationTest {
  private static final CreditBalanceSettings LEDGER = new CreditBalanceSettings(CreditBalanceSettings.BalanceMode.LEDGER);
  private static final CreditBalanceSettings COSMETIC = new CreditBalanceSettings(CreditBalanceSettings.BalanceMode.COSMETIC);
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final IndividualBudgetService budgets = mock(IndividualBudgetService.class);
  private final ProviderCostLedgerPort ledger = mock(ProviderCostLedgerPort.class);
  private final ProviderCostQuotes quotes = mock(ProviderCostQuotes.class);
  private final CourseAiModePort modes = mock(CourseAiModePort.class);
  private final CreditEconomyModePort economies = mock(CreditEconomyModePort.class);
  private final ProviderCostLedgerPort.Claim claim = new ProviderCostLedgerPort.Claim(UUID.randomUUID(), UUID.randomUUID());
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final CallerIdentity actor = CallerIdentity.ofUser(student, "request", "trace");
  private IndividualBudgetInvocation invocation;
  private LogicalInvocationRequest request;

  @BeforeEach
  void fixture() {
    invocation = new IndividualBudgetInvocation(budgets, ledger, quotes, modes, meters, new CohortEconomyModes(economies, LEDGER));
    var binding = new IndividualBudgetSettings.PriceBinding(
        UUID.randomUUID(),
        UUID.randomUUID(),
        "a".repeat(64),
        "ai_model_price:" + UUID.randomUUID(),
        new IndividualBudgetSettings.TokenLimits(1000, 512, IndividualBudgetSettings.TokenBound.BYTE_BPE));
    when(budgets.settings()).thenReturn(new IndividualBudgetSettings(
        IndividualBudgetSettings.Mode.ENFORCE,
        BigDecimal.ONE,
        BigDecimal.ZERO,
        new IndividualBudgetSettings.Activation(Instant.EPOCH, "synthetic-activation", Set.of(course)),
        List.of(binding)));
    when(budgets.initializeForInvocation(course, student, actor))
        .thenReturn(new IndividualBudgetPort.Initialization(UUID.randomUUID(), "READY", UUID.randomUUID()));
    when(modes.modeOf(course)).thenReturn(CourseAiMode.AI_ENABLED);
    when(quotes.envelope(course, List.of(ModelFunction.TUTOR))).thenReturn(new BigDecimal("0.25"));
    when(ledger.begin(any())).thenReturn(new ProviderCostLedgerPort.Admission(claim.requestId(), claim));
    request = LogicalInvocationRequest.tutor(actor, new AiCallAttribution(AiCallDomain.TUTOR, course, student),
        UUID.randomUUID(), "a".repeat(64));
  }

  @Test
  void invalidTutorPricingDoesNotInitializeOrReserveCredit() {
    when(quotes.envelope(course, List.of(ModelFunction.TUTOR)))
        .thenThrow(new EconomicFailure(EconomicFailure.Reason.MISSING_CONFIGURATION));
    var calls = new AtomicInteger();
    var rejected = assertThrows(StudentBudgetRejected.class,
        () -> invocation.invoke(request, Duration.ofSeconds(1), List.of(ModelFunction.TUTOR), calls::incrementAndGet));
    assertEquals(StudentBudgetRejected.Code.AI_PRICING_UNAVAILABLE, rejected.code());
    assertEquals(0, calls.get());
    verify(budgets, org.mockito.Mockito.never()).initializeForInvocation(any(), any(), any());
    verifyNoInteractions(ledger);
  }

  @Test
  void invalidMultidomainPricingDoesNotInitializeOrReserveCredit() {
    when(quotes.multidomainEnvelope(course, List.of(ModelFunction.TUTOR)))
        .thenThrow(new EconomicFailure(EconomicFailure.Reason.MISSING_CONFIGURATION));
    var calls = new AtomicInteger();
    var rejected = assertThrows(StudentBudgetRejected.class,
        () -> invocation.invokeMultidomain(request, Duration.ofSeconds(1), List.of(ModelFunction.TUTOR), calls::incrementAndGet));
    assertEquals(StudentBudgetRejected.Code.AI_PRICING_UNAVAILABLE, rejected.code());
    assertEquals(0, calls.get());
    verify(budgets, org.mockito.Mockito.never()).initializeForInvocation(any(), any(), any());
    verifyNoInteractions(ledger);
  }

  @Test
  void multidomainPricesAreValidatedBeforeInitializationAndReselectedWithTheAvailableBalance() {
    var stages = List.of(ModelFunction.TUTOR);
    when(quotes.multidomainEnvelope(course, stages)).thenReturn(new BigDecimal("0.75"));
    when(ledger.balance(any())).thenReturn(new ProviderCostLedgerPort.Balance(
        BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, true));
    var spendable = BigDecimal.ONE.setScale(8);
    when(quotes.multidomainEnvelope(course, stages, spendable)).thenReturn(new BigDecimal("0.20"));
    assertEquals("reply", invocation.invokeMultidomain(request, Duration.ofSeconds(1), stages, () -> "reply"));
    var order = org.mockito.Mockito.inOrder(quotes, budgets, ledger);
    order.verify(quotes).multidomainEnvelope(course, stages);
    order.verify(budgets).initializeForInvocation(course, student, actor);
    order.verify(ledger).balance(any());
    order.verify(quotes).multidomainEnvelope(course, stages, spendable);
    var admitted = org.mockito.ArgumentCaptor.forClass(ProviderCostLedgerPort.Request.class);
    order.verify(ledger).begin(admitted.capture());
    assertEquals(new BigDecimal("0.20000000"), admitted.getValue().terms().maximumUsd());
    verify(ledger).finish(claim);
  }

  @Test
  void multidomainPriceDependencyFailureDoesNotInitializeCredit() {
    when(quotes.multidomainEnvelope(course, List.of(ModelFunction.TUTOR)))
        .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("synthetic price outage"));
    var rejected = assertThrows(StudentBudgetRejected.class,
        () -> invocation.invokeMultidomain(request, Duration.ofSeconds(1), List.of(ModelFunction.TUTOR), () -> "must not run"));
    assertEquals(StudentBudgetRejected.Code.DEPENDENCY_UNAVAILABLE, rejected.code());
    verify(budgets, org.mockito.Mockito.never()).initializeForInvocation(any(), any(), any());
    verifyNoInteractions(ledger);
  }

  @Test
  void offPreservesBehaviorWithoutAnyFinancialAccess() {
    when(budgets.settings()).thenReturn(new IndividualBudgetSettings(
        null,
        null,
        null,
        new IndividualBudgetSettings.Activation(null, null, null),
        null));
    assertEquals("legacy", invocation.invoke(request, Duration.ofSeconds(1), List.of(ModelFunction.TUTOR), () -> "legacy"));
    verifyNoInteractions(ledger, quotes, modes);
  }

  @Test
  void successfulFlowSharesExplicitContextAndClosesOnlyUnusedEnvelope() {
    assertEquals("reply", invocation.invoke(request, Duration.ofSeconds(1), List.of(ModelFunction.TUTOR), () -> {
      assertNotNull(ProviderCostScope.current());
      return "reply";
    }));
    assertNull(ProviderCostScope.current());
    verify(ledger).finish(claim);
  }

  @Test
  void insufficientOrPendingPoolNeverExecutesBody() {
    when(budgets.initializeForInvocation(course, student, actor))
        .thenReturn(new IndividualBudgetPort.Initialization(UUID.randomUUID(), "PENDING_POOL", null));
    var calls = new AtomicInteger();
    var rejected = assertThrows(StudentBudgetRejected.class,
        () -> invocation.invoke(request, Duration.ofSeconds(1), List.of(ModelFunction.TUTOR), calls::incrementAndGet));
    assertEquals(StudentBudgetRejected.Code.AI_BALANCE_EXHAUSTED, rejected.code());
    assertEquals(0, calls.get());
    verifyNoInteractions(ledger);
  }

  @Test
  void anAbsorbedFinancialFailureStillEscapesThePedagogicalFallback() {
    var rejected = assertThrows(StudentBudgetRejected.class,
        () -> invocation.invoke(request, Duration.ofSeconds(1), List.of(ModelFunction.TUTOR), () -> {
          ProviderCostScope.current().reject(new EconomicFailure(EconomicFailure.Reason.INSUFFICIENT_BALANCE));
          return "fallback must not hide this";
        }));
    assertEquals(StudentBudgetRejected.Code.AI_BALANCE_EXHAUSTED, rejected.code());
    verify(ledger).finish(claim);
    assertNull(ProviderCostScope.current());
  }

  @Test
  void replayAndUnknownModeNeverSendAgain() {
    when(ledger.begin(any())).thenReturn(new ProviderCostLedgerPort.Admission(claim.requestId(), null));
    var calls = new AtomicInteger();
    var replay = assertThrows(StudentBudgetRejected.class,
        () -> invocation.invoke(request, Duration.ofSeconds(1), List.of(ModelFunction.TUTOR), calls::incrementAndGet));
    assertEquals(StudentBudgetRejected.Code.OPERATION_UNAVAILABLE, replay.code());
    when(modes.modeOf(course)).thenReturn(CourseAiMode.UNKNOWN);
    assertThrows(StudentBudgetRejected.class,
        () -> invocation.invoke(request, Duration.ofSeconds(1), List.of(ModelFunction.TUTOR), calls::incrementAndGet));
    assertEquals(0, calls.get());
  }

  @Test
  void workerContextIsPropagatedExplicitlyAndRestoredOnFailure() throws Exception {
    invocation.invoke(request, Duration.ofSeconds(1), List.of(ModelFunction.TUTOR), () -> {
      var captured = ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope.propagate(ProviderCostScope::current);
      try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
        assertNotNull(executor.submit(captured::get).get());
        assertNull(executor.submit(ProviderCostScope::current).get());
      } catch (Exception failure) {
        throw new IllegalStateException(failure);
      }
      return true;
    });
    assertNull(ProviderCostScope.current());
  }

  @Test
  void managedCohortOutsideEnforceIsRejectedInsteadOfDispatchingWithoutDebit() {
    when(budgets.settings()).thenReturn(offSettings());
    when(economies.managed(course)).thenReturn(true);
    var calls = new AtomicInteger();
    assertTrue(invocation.enforces(course));
    var rejected = assertThrows(StudentBudgetRejected.class,
        () -> invocation.invoke(request, Duration.ofSeconds(1), List.of(ModelFunction.TUTOR), calls::incrementAndGet));
    assertEquals(StudentBudgetRejected.Code.AI_PRICING_UNAVAILABLE, rejected.code());
    var multidomain = assertThrows(StudentBudgetRejected.class,
        () -> invocation.invokeMultidomain(request, Duration.ofSeconds(1), List.of(ModelFunction.TUTOR), calls::incrementAndGet));
    assertEquals(StudentBudgetRejected.Code.AI_PRICING_UNAVAILABLE, multidomain.code());
    assertEquals(0, calls.get());
    verifyNoInteractions(ledger, quotes);
    verify(budgets, org.mockito.Mockito.never()).initializeForInvocation(any(), any(), any());
    assertEquals(2.0, meters.counter("llm.gateway.economy.managed.unenforced", "reason", "MANAGED").count());
  }

  @Test
  void anUnreadableModeKeepsV1InsteadOfCuttingTrackingCohorts() {
    // Un MANAGED ya leído no vuelve a la base (JdbcCreditEconomyModes); una
    // falla transitoria no puede cortar Tutor en cohortes TRACKING.
    when(budgets.settings()).thenReturn(offSettings());
    when(economies.managed(course)).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("synthetic"));
    assertFalse(invocation.enforces(course));
    assertEquals("v1", invocation.invoke(request, Duration.ofSeconds(1), List.of(ModelFunction.TUTOR), () -> "v1"));
    verifyNoInteractions(ledger, quotes, modes);
    assertEquals(2.0, meters.counter("llm.gateway.economy.mode.unreadable").count());
    assertEquals(0.0, meters.counter("llm.gateway.economy.managed.unenforced", "reason", "MANAGED").count());
  }

  @Test
  void trackingOrUnenrolledCohortOutsideEnforceKeepsTheV1Behavior() {
    when(budgets.settings()).thenReturn(offSettings());
    when(economies.managed(course)).thenReturn(false);
    assertFalse(invocation.enforces(course));
    assertEquals("v1", invocation.invoke(request, Duration.ofSeconds(1), List.of(ModelFunction.TUTOR), () -> "v1"));
    verifyNoInteractions(ledger, quotes, modes);
  }

  @Test
  void managedCohortInsideEnforceIsAdmittedWithoutReadingItsModeAgain() {
    when(economies.managed(course)).thenReturn(true);
    assertTrue(invocation.enforces(course));
    assertEquals("reply", invocation.invoke(request, Duration.ofSeconds(1), List.of(ModelFunction.TUTOR), () -> "reply"));
    verify(ledger).finish(claim);
    verifyNoInteractions(economies);
  }

  @Test
  void aDispatchWithoutCohortIsNeverManaged() {
    when(budgets.settings()).thenReturn(offSettings());
    assertFalse(invocation.enforces(null));
    assertFalse(invocation.managed(null));
    verifyNoInteractions(economies);
  }

  @Test
  void cosmeticManagedCohortOutsideEnforceDispatchesWithoutAnyEconomicGate() {
    invocation = new IndividualBudgetInvocation(budgets, ledger, quotes, modes, meters,
        new CohortEconomyModes(economies, COSMETIC));
    when(budgets.settings()).thenReturn(offSettings());
    when(economies.managed(course)).thenReturn(true);
    var calls = new AtomicInteger();
    assertTrue(invocation.enforces(course));
    assertEquals(1, invocation.invoke(request, Duration.ofSeconds(1), List.of(ModelFunction.TUTOR), calls::incrementAndGet));
    assertEquals(2, invocation.invokeMultidomain(request, Duration.ofSeconds(1), List.of(ModelFunction.TUTOR),
        calls::incrementAndGet));
    verifyNoInteractions(ledger, quotes, modes);
    verify(budgets, org.mockito.Mockito.never()).initializeForInvocation(any(), any(), any());
    assertEquals(2.0, meters.counter("llm.gateway.economy.managed.cosmetic").count());
    assertEquals(0.0, meters.counter("llm.gateway.economy.managed.unenforced", "reason", "MANAGED").count());
  }

  @Test
  void cosmeticManagedCohortInsideEnforceKeepsTheProtectedAdmission() {
    invocation = new IndividualBudgetInvocation(budgets, ledger, quotes, modes, meters,
        new CohortEconomyModes(economies, COSMETIC));
    when(economies.managed(course)).thenReturn(true);
    assertEquals("reply", invocation.invoke(request, Duration.ofSeconds(1), List.of(ModelFunction.TUTOR), () -> "reply"));
    verify(ledger).finish(claim);
    assertEquals(0.0, meters.counter("llm.gateway.economy.managed.cosmetic").count());
  }

  private static IndividualBudgetSettings offSettings() {
    return new IndividualBudgetSettings(null, null, null, new IndividualBudgetSettings.Activation(null, null, null), null);
  }
}
