package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.AssignAllocation;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CourseBudgetEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CourseBudgetServiceTest {

  private static final UUID COURSE = UUID.fromString("c0a80101-0000-4000-8000-000000000001");
  private static final UUID TEACHER = UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final UUID STUDENT = UUID.fromString("7b1d6c1e-4d7a-4f4e-9a55-0c2f1d3b8a10");
  private static final UUID KEY = UUID.fromString("9d3b0f7e-1c1a-4d55-8f0e-0b3c7f4a1111");
  private static final CallerIdentity ACTOR =
      new CallerIdentity("backoffice-service", TEACHER, "req-1", null);

  private final CourseBudgetPort budgets = mock(CourseBudgetPort.class);
  private final AiConsumptionQueryPort queries = mock(AiConsumptionQueryPort.class);
  private final CourseMembershipPort memberships = mock(CourseMembershipPort.class);
  private final AllocationBookkeeping bookkeeping = mock(AllocationBookkeeping.class);
  private CourseBudgetService service;

  @Test
  void legacyTotalCannotOverwriteIndependentFunding() {
    when(budgets.requiresContributionCommand(COURSE)).thenReturn(true);
    when(budgets.latestBudget(COURSE)).thenReturn(Optional.of(new CourseBudgetEntry(
        UUID.randomUUID(), COURSE, 1, BigDecimal.TEN, TEACHER, null)));
    assertThatThrownBy(() -> service.fixTotal(COURSE, "12", "approved-reason", ACTOR))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.EconomicContractUpgradeRequired.class);
    verify(budgets, never()).appendBudget(any(), org.mockito.ArgumentMatchers.anyInt(), any(), any(), any());
    verify(bookkeeping, never()).audit(anyString(), anyString(), any(), any(), any());
  }

  @Test
  void unchangedLegacyTotalDoesNotCreateAnotherVersionWithIndependentFunding() {
    when(budgets.requiresContributionCommand(COURSE)).thenReturn(true);
    when(budgets.latestBudget(COURSE)).thenReturn(Optional.of(new CourseBudgetEntry(
        UUID.randomUUID(), COURSE, 1, BigDecimal.TEN, TEACHER, null)));
    assertThat(service.fixTotal(COURSE, "10", "approved-reason", ACTOR).current().totalUsd()).isEqualByComparingTo("10");
    verify(budgets, never()).appendBudget(any(), org.mockito.ArgumentMatchers.anyInt(), any(), any(), any());
  }

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    when(bookkeeping.newNode()).thenReturn(new ObjectMapper().createObjectNode());
    when(bookkeeping.replay(any(), any(), anyString())).thenReturn(Optional.empty());
    when(bookkeeping.inTransaction(any()))
        .thenAnswer(call -> call.<Supplier<Object>>getArgument(0).get());
    when(budgets.latestBudget(COURSE)).thenReturn(Optional.empty());
    when(budgets.latestAllocations(COURSE)).thenReturn(Map.of());
    when(queries.consumedByUser(COURSE, true)).thenReturn(Map.of());
    when(memberships.membership(any(), any(), any())).thenReturn(new Membership("STUDENT", "ACTIVE"));
    service = new CourseBudgetService(budgets, queries, memberships, bookkeeping);
  }

  private static AssignAllocation command(List<UUID> ids, String amount) {
    return new AssignAllocation(COURSE, ids, amount, null, KEY, ACTOR);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void physicalSpendWithoutStudentChargesNeverRaisesTheAllocationFloor(boolean protection) {
    var floors = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.LogicalBalanceFloorPort.class);
    service = new CourseBudgetService(budgets, queries, memberships, bookkeeping,
        new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.LogicalBalanceGuard(floors,
            new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayEconomicSettings(true, false, "", protection)));
    when(floors.students(COURSE)).thenReturn(Map.of());
    when(floors.course(COURSE)).thenReturn(BigDecimal.ZERO);
    when(queries.consumedByUser(COURSE, true)).thenReturn(Map.of(STUDENT, new BigDecimal("5")));
    when(budgets.latestAllocations(COURSE)).thenReturn(Map.of(STUDENT, BigDecimal.ONE));
    when(budgets.latestBudget(COURSE)).thenReturn(Optional.of(new CourseBudgetEntry(
        UUID.randomUUID(), COURSE, 1, BigDecimal.TEN, TEACHER, null)));

    assertThat(service.assign(command(List.of(STUDENT), "0.10")).pool().allocatedUsd()).isEqualByComparingTo("0.10");
  }

  @Test
  void recordedFinancialCommitmentsRemainTheFloorWithNewAdmissionsAndProtectionOff() {
    var floors = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.LogicalBalanceFloorPort.class);
    service = new CourseBudgetService(budgets, queries, memberships, bookkeeping,
        new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.LogicalBalanceGuard(floors,
            new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayEconomicSettings(false, false, "", false)));
    when(floors.students(COURSE)).thenReturn(Map.of(STUDENT, new BigDecimal("0.80")));
    when(budgets.latestBudget(COURSE)).thenReturn(Optional.of(new CourseBudgetEntry(
        UUID.randomUUID(), COURSE, 1, BigDecimal.TEN, TEACHER, null)));

    assertThatThrownBy(() -> service.assign(command(List.of(STUDENT), "0.79")))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.consumption.AmountBelowMinimumException.class);
    verify(budgets, never()).appendAllocations(anyString(), any());
  }

  @Test
  void logicalCommitmentsProtectAllocationsWithoutAddingThePhysicalCostAgain() {
    var floors = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.LogicalBalanceFloorPort.class);
    var settings = new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayEconomicSettings(true, true, "");
    service = new CourseBudgetService(budgets, queries, memberships, bookkeeping,
        new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.LogicalBalanceGuard(floors, settings));
    when(floors.students(COURSE)).thenReturn(Map.of(STUDENT, new BigDecimal("0.80")));
    when(floors.course(COURSE)).thenReturn(BigDecimal.ZERO);
    when(queries.consumedByUser(COURSE, true)).thenReturn(Map.of(STUDENT, new BigDecimal("0.50")));
    when(budgets.latestBudget(COURSE)).thenReturn(Optional.of(new CourseBudgetEntry(
        UUID.randomUUID(), COURSE, 1, BigDecimal.ONE, TEACHER, null)));
    assertThatThrownBy(() -> service.assign(command(List.of(STUDENT), "0.79")))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.consumption.AmountBelowMinimumException.class);
    assertThat(service.assign(command(List.of(STUDENT), "0.80")).pool().allocatedUsd()).isEqualByComparingTo("0.80");
  }

  @Test
  void allocationCoveringStudentDebtDoesNotCountThatDebtTwiceAgainstThePool() {
    var floors = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.LogicalBalanceFloorPort.class);
    var settings = new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayEconomicSettings(true, false, "", true);
    service = new CourseBudgetService(budgets, queries, memberships, bookkeeping,
        new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.LogicalBalanceGuard(floors, settings));
    when(floors.students(COURSE)).thenReturn(Map.of(STUDENT, new BigDecimal("1.30")));
    when(floors.course(COURSE)).thenReturn(new BigDecimal("0.30"));
    when(budgets.latestAllocations(COURSE)).thenReturn(Map.of(STUDENT, BigDecimal.ONE));
    when(budgets.latestBudget(COURSE)).thenReturn(Optional.of(new CourseBudgetEntry(
        UUID.randomUUID(), COURSE, 1, new BigDecimal("1.30"), TEACHER, null)));
    assertThat(service.assign(command(List.of(STUDENT), "1.30")).pool().allocatedUsd()).isEqualByComparingTo("1.30");
    assertThatThrownBy(() -> service.assign(command(List.of(STUDENT), "1.31")))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.consumption.BudgetExceededException.class);
  }

  @Test
  void courseCommitmentsCannotBeReassignedOrRemovedAndOffDoesNotReadFloors() {
    var floors = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.LogicalBalanceFloorPort.class);
    var guard = new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.LogicalBalanceGuard(floors,
        new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayEconomicSettings(true, false, ""));
    assertThat(guard.students(COURSE)).isEmpty();
    assertThat(guard.course(COURSE)).isZero();
    org.mockito.Mockito.verifyNoInteractions(floors);
    guard = new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.LogicalBalanceGuard(floors,
        new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayEconomicSettings(true, true, ""));
    service = new CourseBudgetService(budgets, queries, memberships, bookkeeping, guard);
    when(floors.students(COURSE)).thenReturn(Map.of());
    when(floors.course(COURSE)).thenReturn(new BigDecimal("0.75"));
    when(budgets.latestBudget(COURSE)).thenReturn(Optional.of(new CourseBudgetEntry(
        UUID.randomUUID(), COURSE, 1, BigDecimal.ONE, TEACHER, null)));
    assertThatThrownBy(() -> service.fixTotal(COURSE, "0.74", "synthetic", ACTOR))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.consumption.AmountBelowMinimumException.class);
    assertThatThrownBy(() -> service.assign(command(List.of(STUDENT), "0.26")))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.consumption.BudgetExceededException.class);
  }

  @Test
  void aBulkOfMoreThan500StudentsIsRejectedBeforeAnyWork() {
    var ids = new ArrayList<UUID>();
    for (int i = 0; i < 501; i++) {
      ids.add(UUID.randomUUID());
    }

    assertThatThrownBy(() -> service.assign(command(ids, "1")))
        .isInstanceOf(InvalidConsumptionParameterException.class)
        .hasMessageContaining("500");
    verify(bookkeeping, never()).replay(any(), any(), anyString());
  }

  @Test
  void repeatedStudentIdsCountOnce() {
    when(budgets.latestBudget(COURSE))
        .thenReturn(Optional.of(new CourseBudgetEntry(
            UUID.randomUUID(), COURSE, 1, new BigDecimal("1.00"), TEACHER, null)));

    var result = service.assign(command(List.of(STUDENT, STUDENT), "0.60"));

    assertThat(result.students()).hasSize(1);
    assertThat(result.pool().allocatedUsd()).isEqualByComparingTo("0.60");
  }

  @Test
  void aMissingIdentityIsForbidden() {
    var anonymous = new CallerIdentity("backoffice-service", null, "req-1", null);

    assertThatThrownBy(
            () -> service.assign(new AssignAllocation(COURSE, List.of(STUDENT), "1", null, KEY, anonymous)))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> service.fixTotal(COURSE, "1", "x", anonymous))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> service.mine(COURSE, anonymous)).isInstanceOf(CodedException.class);
  }

  @Test
  void aKeyUsedWithAnotherBodyDoesNotTouchTheBudget() {
    when(bookkeeping.replay(any(), any(), anyString()))
        .thenThrow(new IdempotencyConflictException("otro payload", null));

    assertThatThrownBy(() -> service.assign(command(List.of(STUDENT), "1")))
        .isInstanceOf(IdempotencyConflictException.class);
    verify(budgets, never()).appendAllocations(anyString(), any());
  }

  @Test
  void aFailureReleasesTheKeyAndPropagates() {
    when(memberships.membership(any(), any(), any()))
        .thenThrow(LlmErrorCode.SERVICE_UNAVAILABLE.exception("service unavailable"));

    assertThatThrownBy(() -> service.assign(command(List.of(STUDENT), "1")))
        .isInstanceOf(CodedException.class);
    verify(bookkeeping).release(ACTOR, KEY);
    verify(budgets, never()).appendAllocations(anyString(), any());
  }

  @Test
  void aTeacherIsNotAStudentOfTheCourse() {
    when(memberships.membership(any(), any(), any())).thenReturn(new Membership("TEACHER", "ACTIVE"));

    assertThatThrownBy(() -> service.mine(COURSE, ACTOR)).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> service.assign(command(List.of(STUDENT), "1")))
        .isInstanceOf(CodedException.class);
  }
}
