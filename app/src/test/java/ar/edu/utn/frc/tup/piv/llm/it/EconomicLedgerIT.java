package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits.JdbcCreditQueryAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits.JdbcCourseCreditQueryAdapter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseCreditQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.Granularity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.CredentialAttribution;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits.JdbcCreditCallQueryAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditHistoryQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditCallQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import java.util.Map;
import java.util.HashSet;
import java.time.LocalDate;
import java.time.ZoneOffset;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.JdbcEconomicLedgerAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcCreditEconomyQueries;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiModelPricePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.EconomicTelemetry;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalAccounting;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostQuotes;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostSession;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AiModelPriceRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.AccountOpening;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Attempt;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Reservation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Target;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicClaim;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PriceSnapshot;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.ReservationState;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.TokenUsage;
import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.AfterAll;
import org.flywaydb.core.Flyway;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.slf4j.MDC;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doAnswer;

/** PostgreSQL/Flyway reales. Dos adapters con conexiones independientes, sin proveedores. */
class EconomicLedgerIT {
  private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
      DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
  private static final UUID TEACHER = UUID.fromString("10000000-0000-4000-8000-000000000001");
  private final java.util.concurrent.atomic.AtomicReference<Instant> readClock =
      new java.util.concurrent.atomic.AtomicReference<>(Instant.EPOCH);
  private JdbcTemplate jdbc;

  @BeforeAll
  static void migrateIsolatedDatabase() {
    POSTGRES.start();
    Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true).load().migrate();
  }

  @AfterAll
  static void stopIsolatedDatabase() {
    POSTGRES.stop();
  }
  private UUID course;
  private UUID organization;
  private UUID student;
  private EconomicAccount account;
  private JdbcEconomicLedgerAdapter first;
  private JdbcEconomicLedgerAdapter second;
  private OrganizationScopeContext organizationScope;
  private OrganizationScopeContext.Binding organizationBinding;

  @BeforeEach
  void economicFixture() {
    jdbc = new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    course = UUID.randomUUID();
    organization = UUID.randomUUID();
    student = UUID.randomUUID();
    organizationScope = new OrganizationScopeContext();
    organizationBinding = organizationScope.bindOrganization(organization);
    account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    var otherSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    first = adapter(jdbc);
    second = adapter(new JdbcTemplate(otherSource));
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?)", course, organization);
    jdbc.update("insert into llm.course_ai_budget(course_cohort_id,version,total_usd,created_by) values (?,1,10,?)", course, TEACHER);
    jdbc.update("insert into llm.student_ai_allocation"
        + "(course_cohort_id,student_id,allocated_usd,source,idempotency_key,created_by,created_at)"
        + " values (?,?,1,'ADMIN_POOL',?,?,clock_timestamp())", course, student, UUID.randomUUID(), TEACHER);
    first.open(new AccountOpening(account, Instant.EPOCH, BigDecimal.ZERO, "synthetic-opening"));
    jdbc.queryForObject("select llm.credit_import_cohort(?,?,?,'ledger-it','00-11111111111111111111111111111111-1111111111111111-01')",
        Object.class, course, organization, "ledger-it-checkpoint");
  }

  @AfterEach
  void clearOrganizationScope() {
    if (organizationBinding != null) {
      organizationBinding.close();
    }
  }

  @Test
  void lastUnitIsAtomicAcrossTwoInstances() throws Exception {
    var outcomes = race(() -> reserveOrReason(first, operation(UUID.randomUUID(), BigDecimal.ONE)),
        () -> reserveOrReason(second, operation(UUID.randomUUID(), BigDecimal.ONE)));
    assertEquals(1, outcomes.stream().filter("RESERVED"::equals).count());
    assertEquals(1, outcomes.stream().filter("INSUFFICIENT_BALANCE"::equals).count());
    assertEquals(1, countOperations());
  }

  private void managedProvenance() {
    jdbc.update("update llm.credit_economy_cohorts set mode='MANAGED',transition_reference='approved-managed-test'"
        + " where course_cohort_id=?", course);
  }

  private void provenanceMatchesCanonicalLedger() {
    assertTrue(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)",
        Boolean.class, course, course));
  }

  @Test
  void managedLastUnitUsesIndependentConnections() throws Exception {
    managedProvenance();
    lastUnitIsAtomicAcrossTwoInstances();
    provenanceMatchesCanonicalLedger();
  }

  @Test
  void managedProviderEnvelopeIsAtomic() throws Exception {
    managedProvenance();
    providerCostEnvelopeIsAtomicAcrossInstancesAndReplaysNeverDispatch();
    provenanceMatchesCanonicalLedger();
  }

  @Test
  void managedFailoverAttributesFailedAndWinningAttempts() throws Exception {
    managedProvenance();
    providerCostFailoverChargesFailedAndWinningAttemptsOnceAndReleasesOnlyUnusedEnvelope();
    provenanceMatchesCanonicalLedger();
  }

  @Test
  void managedNegativeAdjustmentRestoresOriginalFragments() {
    managedProvenance();
    providerCostRefinementAppliesDeltaAndKeepsSubCentPrecision();
    provenanceMatchesCanonicalLedger();
  }

  @Test
  void managedPositiveAdjustmentKeepsHistoryAndDebt() {
    managedProvenance();
    creditIncreasedEstimateIsASingleNegativeAdjustmentAndHistoricalOpeningStaysConsolidated();
    provenanceMatchesCanonicalLedger();
  }

  @Test
  void managedInitialGrantAndReplay() throws Exception {
    managedProvenance();
    initialGrantIsOncePerCohortAndExistingAssignmentsNeverReceiveAnotherGrant();
    provenanceMatchesCanonicalLedger();
  }

  @Test
  void managedIncrementalCreditsAndReplay() throws Exception {
    managedProvenance();
    topUpsAreIncrementsWithAtomicReplayAuditAndIsolatedNamespace();
    provenanceMatchesCanonicalLedger();
  }

  @Test
  void managedAuditFailureRollsBackAllFragments() {
    managedProvenance();
    failedAuditRollsBackInitialGrantAndTopUpWithoutInventingCredit();
    provenanceMatchesCanonicalLedger();
  }

  @Test
  void managedLostCommitAcknowledgementNeverRedispatches() {
    managedProvenance();
    lostCommitAcknowledgementCannotAuthorizeAnotherDispatch();
    provenanceMatchesCanonicalLedger();
  }

  @Test
  void managedConcurrentRecoveryKeepsExposedUncertainty() throws Exception {
    managedProvenance();
    restartedConcurrentRecoveryWorkersReleaseHeldOnlyAndNeverResendOrDoubleAudit();
    provenanceMatchesCanonicalLedger();
  }

  @Test
  void managedConcurrentConfirmationIsOneCharge() throws Exception {
    managedProvenance();
    concurrentConfirmationHasOneChargeAndFencesTheWrongTerminalOwner();
    provenanceMatchesCanonicalLedger();
  }

  @Test
  void managedConcurrentReleaseIsOneRestitution() throws Exception {
    managedProvenance();
    concurrentReleaseReturnsOnlyOneUnitAndPreservesItsOwner();
    provenanceMatchesCanonicalLedger();
  }

  @Test
  void managedRecoveryPreservesExposedFragments() throws Exception {
    managedProvenance();
    recoveryRacingAnExpiredExposedConfirmationRetainsFunds();
    provenanceMatchesCanonicalLedger();
  }

  @Test
  void managedRecoveryReleasesOnlyUnexposedFragments() throws Exception {
    managedProvenance();
    recoveryRacingAnExpiredHeldConfirmationReleasesOnlyTheUnexposedReservation();
    provenanceMatchesCanonicalLedger();
  }

  @Test
  void managedProviderRecoveryPreservesUncertainAttempts() throws Exception {
    managedProvenance();
    concurrentRecoveryClosesAnExpiredEnvelopeButNeverRefundsExposedUncertainty();
    provenanceMatchesCanonicalLedger();
  }

  @Test
  void managedCrashAfterAuthorizationAcceptsOnlyLateEvidence() {
    managedProvenance();
    crashAfterAuthorizationRetainsFundsAndAcceptsLatePhysicalEvidenceOnly();
    provenanceMatchesCanonicalLedger();
  }

  @Test
  void duplicateReservationReturnsOnlyOneCapabilityAndRejectsChangedCommand() throws Exception {
    var command = operation(UUID.randomUUID(), BigDecimal.ONE);
    var results = race(() -> first.reserve(command, Duration.ofMinutes(1)), () -> second.reserve(command, Duration.ofMinutes(1)));
    assertEquals(results.getFirst().operationId(), results.getLast().operationId());
    assertEquals(1, results.stream().filter(value -> value.claim() != null).count());
    assertReason(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT,
        () -> first.reserve(operation(command.key().idempotencyKey(), new BigDecimal("0.5")), Duration.ofMinutes(1)));
    assertEquals(1, countOperations());
  }

  @Test
  void expiredUnexposedClaimIsReplacedAndOldOwnerIsFenced() {
    var command = operation(UUID.randomUUID(), BigDecimal.ONE);
    var old = first.reserve(command, Duration.ofMinutes(1));
    expire(old.operationId());
    var renewed = second.reserve(command, Duration.ofMinutes(1));
    assertEquals(old.claim().generation() + 1, renewed.claim().generation());
    assertNotEquals(old.claim().token(), renewed.claim().token());
    assertReason(EconomicFailure.Reason.STALE_CLAIM, () -> first.authorize(old.claim(), attempt(1, "A", null)));
    assertReason(EconomicFailure.Reason.STALE_CLAIM, () -> first.release(old.claim()));
    second.release(renewed.claim());
    second.release(renewed.claim());
    assertEquals("RELEASED", state(old.operationId()));
  }

  @Test
  void logicalAuthorizationReplayPreservesOriginalModeButRejectsAChangedAttempt() {
    var held = reserve();
    var target = attempt(1, "A", price());
    var original = new Attempt(target.id(), target.ordinal(), target.target(), target.price(), Boolean.TRUE);
    assertTrue(first.authorize(held.claim(), original));

    // La cohorte pasa de AI_ENABLED a NO_AI y después a UNKNOWN; no es otro despacho.
    assertFalse(second.authorize(held.claim(),
        new Attempt(original.id(), 1, original.target(), original.price(), Boolean.FALSE)));
    assertFalse(second.authorize(held.claim(),
        new Attempt(original.id(), 1, original.target(), original.price(), null)));
    assertEquals(Boolean.TRUE,
        jdbc.queryForObject("select course_ai_enabled from llm.ai_call_log where id = ?", Boolean.class, original.id()));
    for (var changed : List.of(
        new Attempt(original.id(), 2, original.target(), original.price(), Boolean.FALSE),
        new Attempt(original.id(), 1, new Target("B", "other-model", UUID.randomUUID()), original.price(), Boolean.FALSE),
        new Attempt(original.id(), 1, new Target(original.target().provider(), original.target().model(),
            original.target().deploymentId(), new EconomicLedgerPort.CredentialAttribution(UUID.randomUUID(), "GLOBAL")),
            original.price(), Boolean.FALSE),
        new Attempt(original.id(), 1, original.target(), null, Boolean.FALSE))) {
      assertReason(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT, () -> second.authorize(held.claim(), changed));
    }
    assertEquals(1, countAttempts(held.operationId()));
    assertEquals(1, jdbc.queryForObject("select count(*) from llm.gateway_economic_events"
        + " where operation_id = ? and event_type = 'DISPATCH_AUTHORIZED'", Integer.class, held.operationId()));
    assertEquals("EXPOSED", state(held.operationId()));
  }

  @Test
  void standaloneReplayPreservesDisabledSnapshotAndStillChecksRequestIdentity() {
    var operation = new PhysicalAttemptPort.Operation(UUID.randomUUID(), ModelFunction.EVALUATOR,
        new AiCallAttribution(AiCallDomain.EVALUATOR, course, student),
        new LogicalOperation.Trace("synthetic-request", "synthetic-trace"));
    var target = attempt(1, "A", price());
    var original = new Attempt(target.id(), 1, target.target(), target.price(), Boolean.FALSE);
    var request = new PhysicalAttemptPort.Request(operation, original, Instant.now().plusSeconds(30));
    assertTrue(first.prepare(request));
    var changedMode = new Attempt(original.id(), 1, original.target(), original.price(), Boolean.TRUE);
    assertFalse(second.prepare(new PhysicalAttemptPort.Request(operation, changedMode, request.deadline())));
    assertEquals(Boolean.FALSE,
        jdbc.queryForObject("select course_ai_enabled from llm.ai_call_log where id = ?", Boolean.class, original.id()));
    assertReason(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT,
        () -> second.prepare(new PhysicalAttemptPort.Request(operation, changedMode, request.deadline().plusSeconds(1))));
    var otherOperation = new PhysicalAttemptPort.Operation(operation.id(), ModelFunction.TUTOR,
        operation.attribution(), operation.trace());
    assertReason(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT,
        () -> second.prepare(new PhysicalAttemptPort.Request(otherOperation, changedMode, request.deadline())));
    assertEquals(1, jdbc.queryForObject("select count(*) from llm.ai_call_log where id = ?", Integer.class, original.id()));
  }

  @Test
  void authorizationIsCommittedOnceAndRejectsAnOverlappingAttempt() throws Exception {
    var reservation = reserve();
    var attempt = attempt(1, "A", price());
    var results = race(() -> first.authorize(reservation.claim(), attempt), () -> second.authorize(reservation.claim(), attempt));
    assertEquals(1, results.stream().filter(Boolean::booleanValue).count());
    assertEquals("EXPOSED", state(reservation.operationId()));
    assertEquals(1, countAttempts(reservation.operationId()));
    assertReason(EconomicFailure.Reason.ATTEMPT_IN_FLIGHT,
        () -> second.authorize(reservation.claim(), attempt(2, "B", price())));
    assertReason(EconomicFailure.Reason.UNCERTAIN_RESULT, () -> first.release(reservation.claim()));
  }

  @Test
  void failoverRecordsThreePhysicalFactsAndChargesOneLogicalOperation() {
    var reservation = reserve();
    var a = attempt(1, "A", price());
    var b = attempt(2, "B", null);
    var c = attempt(3, "C", price());
    assertTrue(first.authorize(reservation.claim(), a));
    first.record(a.id(), evidence(PhysicalEvidence.Outcome.FAILED, TokenUsage.unknown()));
    assertTrue(second.authorize(reservation.claim(), b));
    second.record(b.id(), evidence(PhysicalEvidence.Outcome.TIMEOUT, TokenUsage.unknown()));
    assertTrue(first.authorize(reservation.claim(), c));
    var valid = evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(100, 20, TokenUsage.Quality.REPORTED));
    first.record(c.id(), valid);
    first.record(c.id(), valid);
    first.confirm(reservation.claim(), c.id());
    second.confirm(reservation.claim(), c.id());
    assertFalse(first.authorize(reservation.claim(), c));
    assertEquals(3, countAttempts(reservation.operationId()));
    assertEquals("CONFIRMED", state(reservation.operationId()));
    assertEquals(1, jdbc.queryForObject("select count(*) from llm.gateway_economic_events"
        + " where operation_id = ? and event_type = 'CONFIRMED'", Integer.class, reservation.operationId()));
    assertNull(jdbc.queryForObject("select cost_usd from llm.ai_call_log where id = ?", BigDecimal.class, b.id()));
    assertEquals(new BigDecimal("0.14000000"),
        jdbc.queryForObject("select cost_usd from llm.ai_call_log where id = ?", BigDecimal.class, c.id()));
    assertReason(EconomicFailure.Reason.OPERATION_CLOSED,
        () -> first.authorize(reservation.claim(), attempt(4, "D", price())));
  }

  @Test
  void crashAfterAuthorizationRetainsFundsAndAcceptsLatePhysicalEvidenceOnly() {
    var reservation = reserve();
    var attempt = attempt(1, "A", price());
    first.authorize(reservation.claim(), attempt);
    expire(reservation.operationId());
    second.recover(100);
    second.recover(100);
    assertEquals("EXPOSED", state(reservation.operationId()));
    assertEquals("UNKNOWN", jdbc.queryForObject("select attempt_state from llm.ai_call_log where id = ?", String.class, attempt.id()));
    assertReason(EconomicFailure.Reason.INSUFFICIENT_BALANCE, () -> second.reserve(operation(UUID.randomUUID(), BigDecimal.ONE),
        Duration.ofMinutes(1)));
    second.record(attempt.id(), evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(1, 2, TokenUsage.Quality.REPORTED)));
    assertReason(EconomicFailure.Reason.STALE_CLAIM, () -> first.confirm(reservation.claim(), attempt.id()));
    var replay = first.reserve(operationFor(reservation), Duration.ofMinutes(1));
    assertNull(replay.claim());
    second.reconcile(reservation.operationId(), reservation.claim().generation(), ReservationState.CONFIRMED, "synthetic-evidence-1");
    second.reconcile(reservation.operationId(), reservation.claim().generation(), ReservationState.CONFIRMED, "synthetic-evidence-1");
    assertEquals("CONFIRMED", state(reservation.operationId()));
  }

  @Test
  void crashBeforeDispatchCanReleaseButNeverSilentlyRedispatchAClosedKey() {
    var command = operation(UUID.randomUUID(), BigDecimal.ONE);
    var held = first.reserve(command, Duration.ofMinutes(1));
    expire(held.operationId());
    second.recover(100);
    assertEquals("RELEASED", state(held.operationId()));
    assertNull(first.reserve(command, Duration.ofMinutes(1)).claim());
    assertNotNull(second.reserve(operation(UUID.randomUUID(), BigDecimal.ONE), Duration.ofMinutes(1)).claim());
  }

  @Test
  void invalidResponseAndUnknownPriceRemainPhysicalFactsWithoutAutomaticCharge() {
    var held = reserve();
    var attempt = attempt(1, "A", null);
    first.authorize(held.claim(), attempt);
    first.record(attempt.id(), evidence(PhysicalEvidence.Outcome.INVALID, new TokenUsage(7, 9, TokenUsage.Quality.ESTIMATED)));
    assertReason(EconomicFailure.Reason.INVALID_EVIDENCE, () -> first.confirm(held.claim(), attempt.id()));
    assertEquals("EXPOSED", state(held.operationId()));
    assertNull(jdbc.queryForObject("select cost_usd from llm.ai_call_log where id = ?", BigDecimal.class, attempt.id()));
    assertEquals("ESTIMATED", jdbc.queryForObject("select usage_quality from llm.ai_call_log where id = ?", String.class, attempt.id()));
  }

  @Test
  void rollbackAfterAttemptInsertDoesNotAuthorizeDispatch() {
    var held = reserve();
    var spied = spy(jdbc);
    doThrow(new DataAccessResourceFailureException("synthetic-event-failure")).when(spied)
        .update(startsWith("insert into llm.gateway_economic_events"), any(), any(), any(), any());
    var broken = adapter(spied);
    var failure = assertThrows(EconomicFailure.class, () -> broken.authorize(held.claim(), attempt(1, "A", price())));
    assertEquals(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE, failure.reason());
    assertInstanceOf(DataAccessResourceFailureException.class, failure.getCause());
    assertEquals("HELD", state(held.operationId()));
    assertEquals(0, countAttempts(held.operationId()));
  }

  @Test
  void rejectsAmbientTransactionsAndUnapprovedHistoryChanges() {
    var transaction = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    transaction.executeWithoutResult(status -> assertThrows(IllegalStateException.class, this::reserve));
    assertReason(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT,
        () -> first.open(new AccountOpening(account, Instant.EPOCH, BigDecimal.ONE, "changed-opening")));
    assertThrows(DataAccessException.class,
        () -> jdbc.update("update llm.gateway_economic_accounts set historical_debit_usd = 0 where id = ?", account.id()));
    assertReason(EconomicFailure.Reason.MISSING_CONFIGURATION,
        () -> first.reserve(operationFor(new EconomicAccount(EconomicAccount.Kind.STUDENT, course, UUID.randomUUID()),
            UUID.randomUUID(), BigDecimal.ONE), Duration.ofMinutes(1)));
  }

  @Test
  void courseAccountProtectsStudentAssignmentsAndSubtractsHistoricalCutoff() {
    var courseAccount = new EconomicAccount(EconomicAccount.Kind.COURSE, course, null);
    first.open(new AccountOpening(courseAccount, Instant.EPOCH, BigDecimal.ONE, "synthetic-course-opening"));
    assertReason(EconomicFailure.Reason.INSUFFICIENT_BALANCE,
        () -> first.reserve(operationFor(courseAccount, UUID.randomUUID(), new BigDecimal("9")), Duration.ofMinutes(1)));
    assertNotNull(first.reserve(operationFor(courseAccount, UUID.randomUUID(), new BigDecimal("8")), Duration.ofMinutes(1)).claim());
    assertNotNull(reserve().claim());
  }

  @Test
  void migrationIsAppliedAndLateTimeoutCannotEraseKnownUsage() {
    assertEquals(Boolean.TRUE, jdbc.queryForObject("select success from llm.flyway_schema_history where version = '140'", Boolean.class));
    var reservation = reserve();
    var attempt = attempt(1, "A", price());
    first.authorize(reservation.claim(), attempt);
    var valid = evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(1, 2, TokenUsage.Quality.REPORTED));
    first.record(attempt.id(), evidence(PhysicalEvidence.Outcome.TIMEOUT, new TokenUsage(1, 2, TokenUsage.Quality.REPORTED)));
    second.record(attempt.id(), evidence(PhysicalEvidence.Outcome.TIMEOUT, TokenUsage.unknown()));
    assertEquals(1, jdbc.queryForObject("select input_tokens from llm.ai_call_log where id = ?", Integer.class, attempt.id()));
    first.record(attempt.id(), valid);
    second.record(attempt.id(), evidence(PhysicalEvidence.Outcome.TIMEOUT, TokenUsage.unknown()));
    assertEquals("VALID", jdbc.queryForObject("select outcome from llm.ai_call_log where id = ?", String.class, attempt.id()));
    assertEquals(1, jdbc.queryForObject("select input_tokens from llm.ai_call_log where id = ?", Integer.class, attempt.id()));
  }


  @Test
  void independentPhysicalAttemptHasNoLogicalPayerAndOneRowAcrossInstances() throws Exception {
    var operation = new PhysicalAttemptPort.Operation(UUID.randomUUID(), ModelFunction.EVALUATOR,
        AiCallAttribution.NONE, new LogicalOperation.Trace("synthetic-request", "synthetic-trace"));
    var attempt = attempt(1, "physical-only", price());
    var request = new PhysicalAttemptPort.Request(operation, attempt, Instant.now().plusSeconds(30));
    var outcomes = race(() -> first.prepare(request), () -> second.prepare(request));
    assertEquals(1, outcomes.stream().filter(Boolean::booleanValue).count());
    first.record(attempt.id(), evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(9, null, TokenUsage.Quality.REPORTED)));
    assertEquals(0, countOperations());
    assertNull(jdbc.queryForObject("select economic_operation_id from llm.ai_call_log where id = ?", UUID.class, attempt.id()));
    assertEquals(9, jdbc.queryForObject("select input_tokens from llm.ai_call_log where id = ?", Integer.class, attempt.id()));
    assertNull(jdbc.queryForObject("select output_tokens from llm.ai_call_log where id = ?", Integer.class, attempt.id()));
    assertNull(jdbc.queryForObject("select cost_usd from llm.ai_call_log where id = ?", BigDecimal.class, attempt.id()));
    assertFalse(second.prepare(request));
    second.record(attempt.id(), evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(null, 3, TokenUsage.Quality.REPORTED)));
    assertEquals(new BigDecimal("0.01500000"),
        jdbc.queryForObject("select cost_usd from llm.ai_call_log where id = ?", BigDecimal.class, attempt.id()));
  }

  @Test
  void independentPhysicalRecoveryDoesNotPermitImplicitRedispatch() {
    var operation = new PhysicalAttemptPort.Operation(UUID.randomUUID(), ModelFunction.EMBEDDING,
        AiCallAttribution.NONE, new LogicalOperation.Trace("synthetic-request", "synthetic-trace"));
    var attempt = attempt(1, "physical-only", null);
    var request = new PhysicalAttemptPort.Request(operation, attempt, Instant.now().plusSeconds(30));
    assertTrue(first.prepare(request));
    jdbc.update("update llm.ai_call_log set dispatch_deadline = clock_timestamp() - interval '1 minute' where id = ?", attempt.id());
    assertEquals(1, second.recoverPhysical(10));
    assertEquals(0, second.recoverPhysical(10));
    assertReason(EconomicFailure.Reason.ATTEMPT_IN_FLIGHT, () -> first.prepare(new PhysicalAttemptPort.Request(operation,
        attempt(2, "B", null), Instant.now().plusSeconds(30))));
    first.record(attempt.id(), evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(10, 0, TokenUsage.Quality.REPORTED)));
    assertEquals("VALID", jdbc.queryForObject("select outcome from llm.ai_call_log where id = ?", String.class, attempt.id()));
  }

  @Test
  void physicalPortCannotBypassLogicalClaimOrConfirmUnrelatedAttempt() {
    var held = reserve();
    var operation = new PhysicalAttemptPort.Operation(held.operationId(), ModelFunction.TUTOR,
        AiCallAttribution.NONE, new LogicalOperation.Trace("synthetic-request", "synthetic-trace"));
    assertReason(EconomicFailure.Reason.INVALID_EVIDENCE,
        () -> first.prepare(new PhysicalAttemptPort.Request(operation, attempt(1, "A", price()), Instant.now().plusSeconds(30))));
    var physicalOperation = new PhysicalAttemptPort.Operation(UUID.randomUUID(), ModelFunction.TUTOR,
        AiCallAttribution.NONE, new LogicalOperation.Trace("synthetic-request", "synthetic-trace"));
    var unrelated = attempt(1, "unrelated", price());
    first.prepare(new PhysicalAttemptPort.Request(physicalOperation, unrelated, Instant.now().plusSeconds(30)));
    first.record(unrelated.id(), evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(1, 1, TokenUsage.Quality.REPORTED)));
    first.authorize(held.claim(), attempt(1, "A", price()));
    assertReason(EconomicFailure.Reason.INVALID_EVIDENCE, () -> first.confirm(held.claim(), unrelated.id()));
    assertReason(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT, () -> first.authorize(held.claim(), unrelated));
  }

  @Test
  void retainedExposureCannotStarveRecoveryOfNeverDispatchedReservations() {
    var a = first.reserve(operation(UUID.randomUUID(), new BigDecimal("0.5")), Duration.ofMinutes(1));
    var b = first.reserve(operation(UUID.randomUUID(), new BigDecimal("0.5")), Duration.ofMinutes(1));
    UUID firstId = jdbc.queryForObject("select o.id from llm.gateway_economic_operations o"
        + " join llm.gateway_economic_accounts a on a.id = o.account_id where a.course_cohort_id = ? order by o.id limit 1",
        UUID.class, course);
    var exposed = firstId.equals(a.operationId()) ? a : b;
    var held = firstId.equals(a.operationId()) ? b : a;
    first.authorize(exposed.claim(), attempt(1, "A", null));
    expire(exposed.operationId());
    expire(held.operationId());
    second.recover(1);
    second.recover(1);
    assertEquals("EXPOSED", state(exposed.operationId()));
    assertEquals("RELEASED", state(held.operationId()));
  }

  @Test
  void dispatchRechecksCurrentAssignmentWithoutDoubleReserving() {
    var held = reserve();
    jdbc.update("insert into llm.student_ai_allocation"
        + "(course_cohort_id,student_id,allocated_usd,source,idempotency_key,created_by,created_at)"
        + " values (?,?,0,'ADMIN_POOL',?,?,clock_timestamp())", course, student, UUID.randomUUID(), TEACHER);
    assertReason(EconomicFailure.Reason.INSUFFICIENT_BALANCE, () -> first.authorize(held.claim(), attempt(1, "A", price())));
    assertEquals("HELD", state(held.operationId()));
    assertEquals(0, countAttempts(held.operationId()));
  }

  @Test
  void priceSnapshotIncludesImmutableCatalogOriginAndEffectiveDate() {
    var prices = new AiModelPriceRepository(jdbc);
    String model = "synthetic-" + UUID.randomUUID();
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.ai_model_price(id,provider,model,usd_per_1k_input,usd_per_1k_output,effective_from)"
        + " values (?,'synthetic',?,1,2,?)", id, model, java.sql.Timestamp.from(Instant.EPOCH));
    var snapshot = prices.findSnapshot("synthetic", model, Instant.now()).orElseThrow();
    assertEquals("ai_model_price:" + id, snapshot.source());
    assertEquals(Instant.EPOCH, snapshot.effectiveFrom());
    assertTrue(prices.findSnapshot("synthetic", "missing-" + UUID.randomUUID(), Instant.now()).isEmpty());
  }


  @Test
  void databaseRejectsRewritingEconomicIdentityTermsAndPrice() {
    var held = reserve();
    var attempt = attempt(1, "A", price());
    first.authorize(held.claim(), attempt);
    assertThrows(DataAccessException.class,
        () -> jdbc.update("update llm.gateway_economic_operations set amount_usd = 0.5 where id = ?", held.operationId()));
    assertThrows(DataAccessException.class,
        () -> jdbc.update("update llm.ai_call_log set price_source = 'changed' where id = ?", attempt.id()));
    assertThrows(DataAccessException.class,
        () -> jdbc.update("update llm.gateway_economic_operations set claim_token = ?, generation = generation + 1 where id = ?",
            UUID.randomUUID(), held.operationId()));
    assertEquals("EXPOSED", state(held.operationId()));
  }


  @Test
  void unknownPhysicalPriceCanBeReconciledOnceWithoutAnotherLogicalCharge() throws Exception {
    var held = reserve();
    var attempt = attempt(1, "A", null);
    first.authorize(held.claim(), attempt);
    first.record(attempt.id(), evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(100, 20, TokenUsage.Quality.REPORTED)));
    first.confirm(held.claim(), attempt.id());
    var resolution = new PhysicalAttemptPort.PriceResolution(attempt.id(), price(), "synthetic-invoice-1");
    var outcomes = race(() -> {
      first.reconcilePrice(resolution);
      return "ok";
    }, () -> {
      second.reconcilePrice(resolution);
      return "ok";
    });
    assertEquals(List.of("ok", "ok"), outcomes);
    assertEquals(new BigDecimal("0.14000000"),
        jdbc.queryForObject("select cost_usd from llm.ai_call_log where id = ?", BigDecimal.class, attempt.id()));
    assertEquals("CONFIRMED", state(held.operationId()));
    assertEquals(1, countOperations());
    assertEquals(1, countAttempts(held.operationId()));
    assertEquals(1, jdbc.queryForObject("select count(*) from llm.gateway_economic_events"
        + " where attempt_id = ? and event_type = 'PRICE_RESOLVED'", Integer.class, attempt.id()));
    assertReason(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT,
        () -> first.reconcilePrice(new PhysicalAttemptPort.PriceResolution(attempt.id(), price(), "different-reference")));
  }

  @Test
  void priceReconciliationRejectsFutureSnapshotsAndCannotOverwriteKnownPrices() {
    var held = reserve();
    var attempt = attempt(1, "A", null);
    first.authorize(held.claim(), attempt);
    var futurePrice = new PriceSnapshot(BigDecimal.ONE, BigDecimal.ONE, "future-synthetic", Instant.now().plusSeconds(3600));
    assertReason(EconomicFailure.Reason.INVALID_EVIDENCE,
        () -> first.reconcilePrice(new PhysicalAttemptPort.PriceResolution(attempt.id(), futurePrice, "future-reference")));
    first.reconcilePrice(new PhysicalAttemptPort.PriceResolution(attempt.id(), price(), "synthetic-invoice"));
    assertThrows(DataAccessException.class,
        () -> jdbc.update("update llm.ai_call_log set price_source = 'changed' where id = ?", attempt.id()));
    assertNull(jdbc.queryForObject("select cost_usd from llm.ai_call_log where id = ?", BigDecimal.class, attempt.id()));
    assertEquals(Boolean.TRUE, jdbc.queryForObject("select success from llm.flyway_schema_history where version = '147'", Boolean.class));
  }


  @Test
  void lockContentionTimesOutWithoutCreatingReservation() throws Exception {
    try (var blocker = jdbc.getDataSource().getConnection(); var executor = Executors.newSingleThreadExecutor()) {
      blocker.setAutoCommit(false);
      try (var statement = blocker.prepareStatement("select pg_advisory_xact_lock(hashtextextended(?, 0))")) {
        statement.setString(1, course.toString());
        statement.execute();
      }
      try {
        var waiting = executor.submit(() -> assertThrows(EconomicFailure.class,
            () -> second.reserve(operation(UUID.randomUUID(), BigDecimal.ONE), Duration.ofMinutes(1))));
        var timeout = waiting.get(10, TimeUnit.SECONDS);
        assertEquals(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE, timeout.reason());
        var dataFailure = assertInstanceOf(DataAccessException.class, timeout.getCause());
        var sqlFailure = assertInstanceOf(SQLException.class, dataFailure.getMostSpecificCause());
        assertEquals("57014", sqlFailure.getSQLState());
        assertEquals(0, countOperations());
      } finally {
        blocker.rollback();
      }
    }
    assertNotNull(reserve().claim());
  }

  @Test
  void fingerprintConflictCannotRenewOrChangeTheOriginalReservation() {
    var command = operation(UUID.randomUUID(), BigDecimal.ONE);
    var held = first.reserve(command, Duration.ofMinutes(1));
    var different = new LogicalOperation(new LogicalOperation.Key(command.key().caller(), command.key().operation(),
        command.key().idempotencyKey(), "b".repeat(64)), command.account(), command.terms(), command.trace(), command.attribution());
    assertReason(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT, () -> second.reserve(different, Duration.ofMinutes(1)));
    expire(held.operationId());
    assertReason(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT, () -> second.reserve(different, Duration.ofMinutes(1)));
    var renewed = second.reserve(command, Duration.ofMinutes(1));
    assertEquals(held.operationId(), renewed.operationId());
    assertEquals(2, renewed.claim().generation());
    assertEquals(1, countOperations());
    assertEquals(1, events(held.operationId(), "CLAIM_RENEWED"));
  }

  @Test
  void accountingIdentityCannotBeReusedAgainstAnotherAccount() {
    var command = operation(UUID.randomUUID(), BigDecimal.ONE);
    first.reserve(command, Duration.ofMinutes(1));
    var otherAccount = new EconomicAccount(EconomicAccount.Kind.STUDENT, UUID.randomUUID(), UUID.randomUUID());
    var different = new LogicalOperation(command.key(), otherAccount, command.terms(), command.trace(),
        new AiCallAttribution(AiCallDomain.TUTOR, otherAccount.courseCohortId(), otherAccount.studentId()));
    assertReason(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT, () -> second.reserve(different, Duration.ofMinutes(1)));
    assertEquals(1, jdbc.queryForObject("select count(*) from llm.gateway_economic_operations"
        + " where caller=? and operation=? and idempotency_key=?", Integer.class,
        command.key().caller(), command.key().operation(), command.key().idempotencyKey()));
  }

  @Test
  void concurrentConfirmationHasOneChargeAndFencesTheWrongTerminalOwner() throws Exception {
    var held = reserve();
    var attempt = attempt(1, "A", price());
    first.authorize(held.claim(), attempt);
    first.record(attempt.id(), evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(1, 2, TokenUsage.Quality.REPORTED)));
    assertEquals(List.of("ok", "ok"), race(() -> {
      first.confirm(held.claim(), attempt.id());
      return "ok";
    }, () -> {
      second.confirm(held.claim(), attempt.id());
      return "ok";
    }));
    assertEquals(1, events(held.operationId(), "CONFIRMED"));
    assertEquals(1, countOperations());
    assertReason(EconomicFailure.Reason.STALE_CLAIM, () -> second.confirm(
        new EconomicClaim(held.operationId(), UUID.randomUUID(), held.claim().generation()), attempt.id()));
    assertReason(EconomicFailure.Reason.INSUFFICIENT_BALANCE,
        () -> second.reserve(operation(UUID.randomUUID(), BigDecimal.ONE), Duration.ofMinutes(1)));
  }

  @Test
  void concurrentReleaseReturnsOnlyOneUnitAndPreservesItsOwner() throws Exception {
    var held = reserve();
    assertEquals(List.of("ok", "ok"), race(() -> {
      first.release(held.claim());
      return "ok";
    }, () -> {
      second.release(held.claim());
      return "ok";
    }));
    assertEquals("RELEASED", state(held.operationId()));
    assertEquals(1, events(held.operationId(), "RELEASED"));
    assertReason(EconomicFailure.Reason.STALE_CLAIM, () -> second.release(
        new EconomicClaim(held.operationId(), UUID.randomUUID(), held.claim().generation())));
    assertNotNull(reserve().claim());
    assertReason(EconomicFailure.Reason.INSUFFICIENT_BALANCE,
        () -> second.reserve(operation(UUID.randomUUID(), BigDecimal.ONE), Duration.ofMinutes(1)));
  }

  @Test
  void recoveryRacingAnExpiredExposedConfirmationRetainsFunds() throws Exception {
    var held = reserve();
    var attempt = attempt(1, "A", price());
    first.authorize(held.claim(), attempt);
    expire(held.operationId());
    var results = race(() -> {
      first.recover(100);
      return "recovered";
    }, () -> {
      assertReason(EconomicFailure.Reason.STALE_CLAIM, () -> second.confirm(held.claim(), attempt.id()));
      return "fenced";
    });
    assertEquals(List.of("recovered", "fenced"), results);
    assertEquals("EXPOSED", state(held.operationId()));
    assertEquals("UNKNOWN", jdbc.queryForObject("select attempt_state from llm.ai_call_log where id=?", String.class, attempt.id()));
    assertEquals(0, events(held.operationId(), "CONFIRMED"));
    assertEquals(1, events(held.operationId(), "RECOVERY_UNCERTAIN"));
    assertReason(EconomicFailure.Reason.INSUFFICIENT_BALANCE,
        () -> second.reserve(operation(UUID.randomUUID(), BigDecimal.ONE), Duration.ofMinutes(1)));
  }

  @Test
  void recoveryRacingAnExpiredHeldConfirmationReleasesOnlyTheUnexposedReservation() throws Exception {
    var held = reserve();
    expire(held.operationId());
    assertEquals(List.of("recovered", "fenced"), race(() -> {
      first.recover(100);
      return "recovered";
    }, () -> {
      assertReason(EconomicFailure.Reason.STALE_CLAIM, () -> second.confirm(held.claim(), UUID.randomUUID()));
      return "fenced";
    }));
    assertEquals("RELEASED", state(held.operationId()));
    assertEquals(0, countAttempts(held.operationId()));
    assertEquals(1, events(held.operationId(), "RELEASED"));
    assertEquals(0, events(held.operationId(), "CONFIRMED"));
    assertNotNull(reserve().claim());
  }

  @Test
  void retryingTheSameProviderUsesAnotherPhysicalIdentityButOneLogicalCharge() {
    var held = reserve();
    var failed = attempt(1, "same-provider", price());
    first.authorize(held.claim(), failed);
    first.record(failed.id(), evidence(PhysicalEvidence.Outcome.FAILED, TokenUsage.unknown()));
    assertFalse(second.authorize(held.claim(), failed));
    var retried = attempt(2, "same-provider", price());
    assertTrue(second.authorize(held.claim(), retried));
    second.record(retried.id(), evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(5, 6, TokenUsage.Quality.REPORTED)));
    second.confirm(held.claim(), retried.id());
    assertEquals(2, countAttempts(held.operationId()));
    assertEquals(1, countOperations());
    assertEquals(1, events(held.operationId(), "CONFIRMED"));
  }

  @Test
  void latePhysicalEvidenceDuringFailoverDoesNotAutomaticallyChooseOrChargeTheWinner() {
    var held = reserve();
    var a = attempt(1, "A", price());
    var b = attempt(2, "B", price());
    first.authorize(held.claim(), a);
    first.record(a.id(), evidence(PhysicalEvidence.Outcome.TIMEOUT, TokenUsage.unknown()));
    second.authorize(held.claim(), b);
    var late = evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(3, 4, TokenUsage.Quality.REPORTED));
    first.record(a.id(), late);
    assertEquals("EXPOSED", state(held.operationId()));
    assertEquals(0, events(held.operationId(), "CONFIRMED"));
    second.record(b.id(), evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(5, 6, TokenUsage.Quality.REPORTED)));
    second.confirm(held.claim(), b.id());
    first.record(a.id(), late);
    assertEquals(b.id(), jdbc.queryForObject("select winning_attempt_id from llm.gateway_economic_operations where id=?",
        UUID.class, held.operationId()));
    assertEquals(2, countAttempts(held.operationId()));
    assertEquals(1, events(held.operationId(), "CONFIRMED"));
    assertEquals(new BigDecimal("0.01100000"),
        jdbc.queryForObject("select cost_usd from llm.ai_call_log where id=?", BigDecimal.class, a.id()));
  }

  @Test
  void lostCommitAcknowledgementCannotAuthorizeAnotherDispatch() {
    var held = reserve();
    var attempt = attempt(1, "A", price());
    var manager = spy(new DataSourceTransactionManager(jdbc.getDataSource()));
    doAnswer(call -> {
      call.callRealMethod();
      throw new TransactionSystemException("synthetic-lost-ack", new SQLException("synthetic-connection-loss", "08006"));
    }).when(manager).commit(any(TransactionStatus.class));
    var uncertain = new JdbcEconomicLedgerAdapter(jdbc, manager);
    assertReason(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE, () -> uncertain.authorize(held.claim(), attempt));
    assertEquals("EXPOSED", state(held.operationId()));
    assertEquals(1, countAttempts(held.operationId()));
    assertFalse(second.authorize(held.claim(), attempt));
    assertEquals(1, events(held.operationId(), "DISPATCH_AUTHORIZED"));
    expire(held.operationId());
    second.recover(100);
    assertEquals("EXPOSED", state(held.operationId()));
    assertEquals("UNKNOWN", jdbc.queryForObject("select attempt_state from llm.ai_call_log where id=?", String.class, attempt.id()));
  }

  private int events(UUID operationId, String type) {
    return jdbc.queryForObject("select count(*) from llm.gateway_economic_events where operation_id=? and event_type=?",
        Integer.class, operationId, type);
  }

  @Test
  void fullHttpRequestIdentitySurvivesLogicalAndPhysicalPersistence() {
    var base = operation(UUID.randomUUID(), BigDecimal.ONE);
    var command = new LogicalOperation(base.key(), base.account(), base.terms(),
        new LogicalOperation.Trace("r".repeat(200), "synthetic-trace"), base.attribution());
    var reservation = first.reserve(command, Duration.ofMinutes(1));
    var physical = attempt(1, "synthetic", null);
    assertTrue(first.authorize(reservation.claim(), physical));
    assertEquals("r".repeat(200), jdbc.queryForObject(
        "select request_id from llm.gateway_economic_operations where id = ?", String.class, reservation.operationId()));
    assertEquals("r".repeat(200), jdbc.queryForObject(
        "select request_id from llm.ai_call_log where id = ?", String.class, physical.id()));
  }

  @Test
  void logicalFloorsUseTheCanonicalLedgerAndNeverMultiplyHistoricalDebits() {
    var floors = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.JdbcLogicalBalanceFloorAdapter(jdbc);
    assertThrows(IllegalStateException.class, () -> floors.students(course));
    assertThrows(IllegalStateException.class, () -> floors.course(course));
    var one = first.reserve(operation(UUID.randomUUID(), new BigDecimal("0.25")), Duration.ofMinutes(1));
    var two = first.reserve(operation(UUID.randomUUID(), new BigDecimal("0.25")), Duration.ofMinutes(1));
    first.release(two.claim());
    var payer = new EconomicAccount(EconomicAccount.Kind.COURSE, course, null);
    first.open(new AccountOpening(payer, Instant.EPOCH, new BigDecimal("0.20"), "synthetic-course-opening"));
    first.reserve(operationFor(payer, UUID.randomUUID(), new BigDecimal("0.30")), Duration.ofMinutes(1));
    first.reserve(operationFor(payer, UUID.randomUUID(), new BigDecimal("0.40")), Duration.ofMinutes(1));
    var transactions = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    transactions.executeWithoutResult(status -> {
      new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseBudgetRepository(jdbc).lockCourse(course);
      assertEquals(0, floors.students(course).get(student).compareTo(new BigDecimal("0.25")));
      assertEquals(0, floors.course(course).compareTo(new BigDecimal("0.90")));
    });
    first.authorize(one.claim(), attempt(1, "synthetic", null));
    expire(one.operationId());
    first.recover(100);
    transactions.executeWithoutResult(status ->
        assertEquals(0, floors.students(course).get(student).compareTo(new BigDecimal("0.25"))));
  }

  @Test
  void administrativeReductionAndReservationSerializeOnTheSameCourseLock() throws Exception {
    var command = operation(UUID.randomUUID(), BigDecimal.ONE);
    var results = race(() -> reserveOrReason(first, command), () -> {
      var transactions = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
      return transactions.execute(status -> {
        var budgets = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseBudgetRepository(jdbc);
        budgets.lockCourse(course);
        var floors = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.JdbcLogicalBalanceFloorAdapter(jdbc);
        if (floors.students(course).getOrDefault(student, BigDecimal.ZERO).signum() > 0) {
          return "PROTECTED";
        }
        jdbc.update("insert into llm.student_ai_allocation"
            + "(course_cohort_id,student_id,allocated_usd,source,idempotency_key,created_by,created_at)"
            + " values (?,?,0,'ADMIN_POOL',?,?,clock_timestamp())", course, student, UUID.randomUUID(), TEACHER);
        return "REDUCED";
      });
    });
    assertTrue(results.equals(List.of("RESERVED", "PROTECTED"))
        || results.equals(List.of("INSUFFICIENT_BALANCE", "REDUCED")));
  }

  private JdbcEconomicLedgerAdapter adapter(JdbcTemplate template) {
    return new JdbcEconomicLedgerAdapter(template, new DataSourceTransactionManager(template.getDataSource()),
        new AuditRepository(template));
  }

  @Test
  void initialGrantIsOncePerCohortAndExistingAssignmentsNeverReceiveAnotherGrant() throws Exception {
    var newcomer = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, UUID.randomUUID());
    var opening = new AccountOpening(newcomer, Instant.EPOCH, BigDecimal.ZERO, "approved-prospective-cutover");
    var results = race(() -> first.initialize(opening, new BigDecimal("0.5"), creditActor()),
        () -> second.initialize(opening, new BigDecimal("0.5"), creditActor()));
    assertEquals(results.getFirst().allocationId(), results.getLast().allocationId());
    assertEquals("READY", results.getFirst().status());
    assertEquals(0, first.balance(newcomer).allocatedUsd().compareTo(new BigDecimal("0.5")));
    first.initialize(new AccountOpening(account, Instant.EPOCH, BigDecimal.ZERO, "preserve-existing-opening"),
        new BigDecimal("5"), creditActor());
    assertEquals(0, first.balance(account).allocatedUsd().compareTo(BigDecimal.ONE));
    assertEquals(1, jdbc.queryForObject("select count(*) from llm.student_ai_allocation where student_id = ?",
        Integer.class, newcomer.studentId()));
    assertNull(jdbc.queryForObject("select created_by from llm.student_ai_allocation where student_id = ?",
        UUID.class, newcomer.studentId()));
    assertEquals("llm-service", jdbc.queryForObject("select actor_service from llm.student_ai_allocation where student_id = ?",
        String.class, newcomer.studentId()));
    assertEquals(1, jdbc.queryForObject("select count(*) from llm.audit_events where action = 'AI_BUDGET_INITIALIZED'"
        + " and resource_id = ?", Integer.class, results.getFirst().allocationId()));
  }

  @Test
  void initialGrantWaitsForPoolAndPreservesItsOriginalConfiguredAmount() {
    var newcomer = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, UUID.randomUUID());
    var opening = new AccountOpening(newcomer, Instant.EPOCH, BigDecimal.ZERO, "approved-prospective-cutover");
    assertEquals("PENDING_POOL", first.initialize(opening, new BigDecimal("20"), creditActor()).status());
    assertEquals(0, first.balance(newcomer).allocatedUsd().signum());
    jdbc.update("insert into llm.course_ai_budget(course_cohort_id,version,total_usd,created_by) values (?,2,30,?)", course, TEACHER);
    assertEquals("READY", first.initialize(opening, new BigDecimal("25"), creditActor()).status());
    assertEquals(0, first.balance(newcomer).allocatedUsd().compareTo(new BigDecimal("20")));
    assertEquals("UNINITIALIZED", first.initialization(UUID.randomUUID()).status());
  }

  @Test
  void topUpsAreIncrementsWithAtomicReplayAuditAndIsolatedNamespace() throws Exception {
    var command = topUp(student, UUID.randomUUID(), new BigDecimal("0.25"));
    var results = race(() -> first.topUp(command), () -> second.topUp(command));
    assertEquals(results.getFirst().id(), results.getLast().id());
    assertEquals(0, first.balance(account).allocatedUsd().compareTo(new BigDecimal("1.25")));
    assertReason(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT,
        () -> first.topUp(topUp(UUID.randomUUID(), command.key(), command.amountUsd())));
    assertReason(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT,
        () -> first.topUp(topUp(student, command.key(), BigDecimal.ONE)));
    assertEquals(1, jdbc.queryForObject("select count(*) from llm.audit_events where resource_id = ?",
        Integer.class, results.getFirst().id()));
    var page = first.credits(course, student, null, 1);
    assertEquals(results.getFirst().id(), page.items().getFirst().id());
    assertEquals(page.items().getFirst().id(), page.nextCursor());
    var last = first.credits(course, student, page.nextCursor(), 1);
    assertEquals(1, last.items().size());
    assertNull(last.nextCursor());
    assertThrows(IllegalArgumentException.class, () -> first.credits(course, student, UUID.randomUUID(), 1));
    assertThrows(IllegalArgumentException.class, () -> first.credits(course, student, null, 101));
    assertThrows(BudgetExceededException.class, () -> first.topUp(topUp(student, UUID.randomUUID(), new BigDecimal("10"))));
  }

  @Test
  void failedAuditRollsBackInitialGrantAndTopUpWithoutInventingCredit() {
    var failing = new JdbcEconomicLedgerAdapter(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()),
        (action, type, resource, actor, details) -> { throw new IllegalStateException("synthetic audit unavailable"); });
    assertThrows(IllegalStateException.class, () -> failing.topUp(topUp(student, UUID.randomUUID(), BigDecimal.ONE)));
    assertEquals(0, first.balance(account).allocatedUsd().compareTo(BigDecimal.ONE));
    var newcomer = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, UUID.randomUUID());
    var opening = new AccountOpening(newcomer, Instant.EPOCH, BigDecimal.ZERO, "synthetic-opening");
    assertThrows(IllegalStateException.class, () -> failing.initialize(opening, BigDecimal.ONE, creditActor()));
    assertFalse(first.balance(newcomer).opened());
    assertEquals("UNINITIALIZED", first.initialization(newcomer.id()).status());
  }

  private IndividualBudgetPort.TopUp topUp(UUID recipient, UUID key, BigDecimal amount) {
    return new IndividualBudgetPort.TopUp(new EconomicAccount(EconomicAccount.Kind.STUDENT, course, recipient),
        amount, "synthetic top-up", key, creditActor(), true);
  }

  private CallerIdentity creditActor() {
    return CallerIdentity.ofUser(TEACHER, "synthetic-request", "synthetic-trace");
  }

  @Test
  void providerCostEnvelopeIsAtomicAcrossInstancesAndReplaysNeverDispatch() throws Exception {
    var command = costRequest(UUID.randomUUID(), BigDecimal.ONE);
    var results = race(() -> first.begin(command), () -> second.begin(command));
    assertEquals(results.getFirst().requestId(), results.getLast().requestId());
    assertEquals(1, results.stream().filter(value -> value.claim() != null).count());
    assertEquals(0, first.balance(account).availableUsd().signum());
    assertReason(EconomicFailure.Reason.INSUFFICIENT_BALANCE,
        () -> second.begin(costRequest(UUID.randomUUID(), new BigDecimal("0.00000001"))));
    var changed = new ProviderCostLedgerPort.Request(account,
        new LogicalOperation.Key(command.key().caller(), command.key().operation(), command.key().idempotencyKey(), "b".repeat(64)),
        command.attribution(), command.terms(), command.trace());
    assertReason(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT, () -> first.begin(changed));
    var fresh = results.stream().filter(value -> value.claim() != null).findFirst().orElseThrow();
    assertEquals(0, first.capacity(fresh.claim()).compareTo(BigDecimal.ONE));
    assertEquals(first.capacity(fresh.claim()), second.capacity(fresh.claim()));
    assertReason(EconomicFailure.Reason.STALE_CLAIM,
        () -> second.capacity(new ProviderCostLedgerPort.Claim(fresh.requestId(), UUID.randomUUID())));
    first.finish(fresh.claim());
    second.finish(fresh.claim());
    assertEquals(0, first.balance(account).reservedUsd().signum());
    assertNull(first.begin(command).claim());
    assertReason(EconomicFailure.Reason.OPERATION_CLOSED, () -> first.capacity(fresh.claim()));
  }

  @Test
  void providerCostFailoverChargesFailedAndWinningAttemptsOnceAndReleasesOnlyUnusedEnvelope() throws Exception {
    var admission = first.begin(costRequest(UUID.randomUUID(), BigDecimal.ONE));
    UUID child = UUID.randomUUID();
    var failed = costAttempt(child, 1);
    assertTrue(first.authorize(admission.claim(), failed, new BigDecimal("0.4")));
    assertEquals(0, second.capacity(admission.claim()).compareTo(new BigDecimal("0.6")));
    assertFalse(second.authorize(admission.claim(), failed, new BigDecimal("0.4")));
    first.record(failed.attempt().id(), evidence(PhysicalEvidence.Outcome.FAILED,
        new TokenUsage(100, 50, TokenUsage.Quality.REPORTED)));
    assertEquals(0, first.capacity(admission.claim()).compareTo(new BigDecimal("0.8")));
    var winner = costAttempt(child, 2);
    assertTrue(first.authorize(admission.claim(), winner, new BigDecimal("0.4")));
    var reply = evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(100, 50, TokenUsage.Quality.REPORTED));
    race(() -> { first.record(winner.attempt().id(), reply); return true; },
        () -> { second.record(winner.attempt().id(), reply); return true; });
    first.finish(admission.claim());
    assertEquals(0, first.balance(account).settledUsd().compareTo(new BigDecimal("0.4")));
    assertEquals(0, first.balance(account).reservedUsd().signum());
    assertEquals(0, first.balance(account).availableUsd().compareTo(new BigDecimal("0.6")));
    assertEquals(2, countAttempts(child));
    assertEquals("CONFIRMED", state(child));
    assertEquals(2, jdbc.queryForObject("select count(*) from llm.gateway_economic_entries where account_id = ?",
        Integer.class, account.id()));
    assertThrows(DataAccessException.class, () -> jdbc.update(
        "update llm.gateway_economic_entries set delta_usd = 0 where account_id = ?", account.id()));
  }

  @Test
  void providerCostPartialUnknownAndLateOverrunNeverDisappear() {
    var admission = first.begin(costRequest(UUID.randomUUID(), BigDecimal.ONE));
    var physical = costAttempt(UUID.randomUUID(), 1);
    first.authorize(admission.claim(), physical, BigDecimal.ONE);
    first.record(physical.attempt().id(), evidence(PhysicalEvidence.Outcome.UNKNOWN, TokenUsage.unknown()));
    first.finish(admission.claim());
    assertEquals(0, first.balance(account).reservedUsd().compareTo(BigDecimal.ONE));
    assertEquals("EXPOSED", state(physical.operation().id()));
    first.record(physical.attempt().id(), evidence(PhysicalEvidence.Outcome.UNKNOWN,
        new TokenUsage(100, null, TokenUsage.Quality.REPORTED)));
    assertEquals(0, first.balance(account).settledUsd().compareTo(new BigDecimal("0.1")));
    assertEquals(0, first.balance(account).reservedUsd().compareTo(new BigDecimal("0.9")));
    assertNull(jdbc.queryForObject("select cost_usd from llm.ai_call_log where id = ?",
        BigDecimal.class, physical.attempt().id()));
    first.record(physical.attempt().id(), evidence(PhysicalEvidence.Outcome.VALID,
        new TokenUsage(100, 600, TokenUsage.Quality.REPORTED)));
    assertEquals(0, first.balance(account).settledUsd().compareTo(new BigDecimal("1.3")));
    assertEquals(0, first.balance(account).availableUsd().compareTo(new BigDecimal("-0.3")));
    assertEquals("CONFIRMED", state(physical.operation().id()));
    assertReason(EconomicFailure.Reason.INSUFFICIENT_BALANCE,
        () -> first.begin(costRequest(UUID.randomUUID(), new BigDecimal("0.01"))));
    assertFalse(first.authorize(admission.claim(), physical, BigDecimal.ONE));
    assertReason(EconomicFailure.Reason.OPERATION_CLOSED,
        () -> first.authorize(admission.claim(), costAttempt(UUID.randomUUID(), 1), BigDecimal.ONE));
    jdbc.update("insert into llm.course_ai_budget(course_cohort_id,version,total_usd,created_by) values (?,2,1.3,?)", course, TEACHER);
    first.topUp(topUp(student, UUID.randomUUID(), new BigDecimal("0.3")));
    assertEquals(0, first.balance(account).availableUsd().signum());
    assertEquals(0, first.balance(new EconomicAccount(EconomicAccount.Kind.COURSE, course, null)).availableUsd().signum());
    assertThrows(BudgetExceededException.class,
        () -> first.topUp(topUp(student, UUID.randomUUID(), new BigDecimal("0.01"))));
  }

  @Test
  void providerCostHttpRejectionWithoutUsageKeepsTheReservation() {
    var command = costRequest(UUID.randomUUID(), BigDecimal.ONE);
    var admission = first.begin(command);
    var physical = costAttempt(UUID.randomUUID(), 1);
    assertTrue(first.authorize(admission.claim(), physical, BigDecimal.ONE));
    first.record(physical.attempt().id(), evidence(PhysicalEvidence.Outcome.FAILED, TokenUsage.unknown()));
    first.finish(admission.claim());
    assertEquals(0, first.balance(account).reservedUsd().compareTo(BigDecimal.ONE));
    assertEquals(0, first.balance(account).settledUsd().signum());
    assertEquals("EXPOSED", state(physical.operation().id()));
    assertNull(first.begin(command).claim());
    assertFalse(first.authorize(admission.claim(), physical, BigDecimal.ONE));
  }

  @Test
  void providerCostSuccessfulResponseWithoutUsageKeepsTheReservation() {
    var command = costRequest(UUID.randomUUID(), BigDecimal.ONE);
    var admission = first.begin(command);
    var physical = costAttempt(UUID.randomUUID(), 1);
    assertTrue(first.authorize(admission.claim(), physical, BigDecimal.ONE));
    first.record(physical.attempt().id(), evidence(PhysicalEvidence.Outcome.VALID, TokenUsage.unknown()));
    first.finish(admission.claim());
    assertEquals(0, first.balance(account).reservedUsd().compareTo(BigDecimal.ONE));
    assertEquals(0, first.balance(account).settledUsd().signum());
    assertEquals("EXPOSED", state(physical.operation().id()));
    assertNull(first.begin(command).claim());
  }

  @Test
  void modelContextGatewayRetainsTheFullReservationWhenReplyHasNoUsage() throws InterruptedException {
    var dispatched = dispatchGroqContext(new ProviderReply.ReportedUsage(null, null), false);
    assertEquals(0, first.balance(account).reservedUsd().compareTo(dispatched.maximumUsd()));
    assertEquals(0, first.balance(account).settledUsd().signum());
    long remainingMs = Duration.between(Instant.now(), dispatched.deadline()).toMillis();
    if (remainingMs > 0) {
      Thread.sleep(remainingMs + 500);
    }
    assertTrue(first.recoverRequests(500) >= 1);
    first.recover(10);
    assertEquals(0, first.balance(account).reservedUsd().compareTo(dispatched.maximumUsd()));
    assertNotNull(jdbc.queryForObject("select closed_at from llm.gateway_economic_requests where id = ?",
        java.sql.Timestamp.class, dispatched.requestId()));
    assertEquals(1, jdbc.queryForObject("select count(*) from llm.gateway_economic_operations"
        + " where account_id = ? and settlement_mode = 'PROVIDER_COST' and state = 'EXPOSED'",
        Integer.class, account.id()));
  }

  @Test
  void modelContextGatewaySettlesReportedUsageAndReleasesTheRemainder() {
    var dispatched = dispatchGroqContext(new ProviderReply.ReportedUsage(100, 50), true);
    assertEquals(0, dispatched.maximumUsd().compareTo(new BigDecimal("0.01996800")));
    assertEquals(0, first.balance(account).settledUsd().compareTo(new BigDecimal("0.00004500")));
    assertEquals(0, first.balance(account).reservedUsd().signum());
    assertEquals(1, jdbc.queryForObject("select count(*) from llm.gateway_economic_operations"
        + " where account_id = ? and settlement_mode = 'PROVIDER_COST' and state = 'CONFIRMED'",
        Integer.class, account.id()));
  }

  private GroqDispatch dispatchGroqContext(ProviderReply.ReportedUsage reported, boolean finish) {
    var fixture = groqContextFixture();
    var original = costRequest(UUID.randomUUID(), fixture.maximumUsd());
    Instant deadline = Instant.now().plusSeconds(finish ? 60 : 5);
    var command = new ProviderCostLedgerPort.Request(original.account(), original.key(), original.attribution(),
        new ProviderCostLedgerPort.RequestTerms(fixture.maximumUsd(), BigDecimal.ZERO, deadline), original.trace());
    var admission = first.begin(command);
    var financial = new ProviderCostSession(first, admission.claim(), deadline);
    var attribution = new AiCallAttribution(AiCallDomain.TUTOR, course, student);
    try (var request = MDC.putCloseable(TraceContext.REQUEST_ID_MDC_KEY, "groq-context-it");
         var trace = MDC.putCloseable(TraceContext.TRACEPARENT_MDC_KEY, "synthetic-trace")) {
      ProviderCostScope.with(financial, () -> GatewayPhysicalScope.operation(() ->
          fixture.accounting().execute(ModelFunction.TUTOR, attribution, Duration.ofSeconds(5), session -> {
            session.prepare(fixture.target(), fixture.bounds());
            session.reply(new ProviderReply("ok", reported.inputTokens() == null ? 0 : reported.inputTokens(),
                reported.outputTokens() == null ? 0 : reported.outputTokens(), null, reported), 99);
            session.finish(PhysicalEvidence.Outcome.VALID);
            return null;
          })));
    }
    if (finish) {
      financial.finish();
    }
    return new GroqDispatch(fixture.maximumUsd(), admission.requestId(), deadline);
  }

  private GroqContextFixture groqContextFixture() {
    UUID deployment = UUID.randomUUID();
    UUID credentialId = UUID.randomUUID();
    String model = "openai/gpt-oss-120b";
    var configuration = Map.of("baseUrl", "https://api.groq.com/openai/v1");
    String hash = ProviderCostQuotes.configurationFingerprint(configuration);
    String source = "ai_model_price:" + UUID.randomUUID();
    var price = new PriceSnapshot(new BigDecimal("0.000150"), new BigDecimal("0.000600"), source, Instant.EPOCH);
    var binding = new IndividualBudgetSettings.PriceBinding(deployment, credentialId, hash, source,
        new IndividualBudgetSettings.TokenLimits(131072, 512, IndividualBudgetSettings.TokenBound.MODEL_CONTEXT));
    var settings = new IndividualBudgetSettings(IndividualBudgetSettings.Mode.ENFORCE, BigDecimal.ONE, BigDecimal.ZERO,
        new IndividualBudgetSettings.Activation(Instant.EPOCH, "groq-context-it", Set.of(course)), List.of(binding));
    var prices = mock(AiModelPricePort.class);
    var deployments = mock(ModelDeploymentPort.class);
    var credentials = mock(ProviderCredentialPort.class);
    var credential = mock(ProviderCredentialPort.Credential.class);
    when(prices.findSnapshot(any(), any(), any())).thenReturn(Optional.of(price));
    when(deployments.credentialOf(deployment)).thenReturn(Optional.of(credentialId));
    when(deployments.byId(deployment)).thenReturn(Optional.of(
        new ModelDeploymentSummary(deployment, "openai-compatible", model, "1", "ENABLED")));
    when(credentials.get(credentialId)).thenReturn(Optional.of(credential));
    when(credential.id()).thenReturn(credentialId);
    when(credential.providerKey()).thenReturn("openai-compatible");
    when(credential.configuration()).thenReturn(configuration);
    var quotes = new ProviderCostQuotes(settings, prices, mock(FunctionModelAssignmentPort.class), deployments, credentials);
    var target = new Target("openai-compatible", model, deployment, new CredentialAttribution(credentialId, "GLOBAL"));
    var bounds = new ProviderCostQuotes.DispatchBounds(130, 512, hash);
    BigDecimal maximum = quotes.quote(target, price, bounds).maximumUsd();
    var accounting = new GatewayPhysicalAccounting(first, prices, new EconomicTelemetry(new SimpleMeterRegistry()),
        true, null, quotes);
    return new GroqContextFixture(accounting, target, bounds, maximum);
  }

  private record GroqContextFixture(GatewayPhysicalAccounting accounting, Target target,
      ProviderCostQuotes.DispatchBounds bounds, BigDecimal maximumUsd) { }

  private record GroqDispatch(BigDecimal maximumUsd, UUID requestId, Instant deadline) { }

  @Test
  void providerCostRefinementAppliesDeltaAndKeepsSubCentPrecision() {
    var admission = first.begin(costRequest(UUID.randomUUID(), BigDecimal.ONE));
    var physical = costAttempt(UUID.randomUUID(), 1);
    first.authorize(admission.claim(), physical, BigDecimal.ONE);
    first.record(physical.attempt().id(), evidence(PhysicalEvidence.Outcome.VALID,
        new TokenUsage(10, 10, TokenUsage.Quality.ESTIMATED)));
    first.finish(admission.claim());
    assertEquals(0, first.balance(account).settledUsd().compareTo(new BigDecimal("0.03")));
    var reported = evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(1, 1, TokenUsage.Quality.REPORTED));
    second.record(physical.attempt().id(), reported);
    first.record(physical.attempt().id(), reported);
    assertEquals(0, first.balance(account).settledUsd().compareTo(new BigDecimal("0.003")));
    assertEquals(2, jdbc.queryForObject("select count(*) from llm.gateway_economic_entries where account_id = ?",
        Integer.class, account.id()));
    assertEquals(0, jdbc.queryForObject("select min(delta_usd) from llm.gateway_economic_entries where account_id = ?",
        BigDecimal.class, account.id()).compareTo(new BigDecimal("-0.027")));
  }

  @Test
  void explicitZeroPriceIsARealSettlementAndNotAnUnknownCost() {
    var admitted = first.begin(costRequest(UUID.randomUUID(), BigDecimal.ZERO));
    var base = costAttempt(UUID.randomUUID(), 1);
    var zero = new PriceSnapshot(BigDecimal.ZERO, BigDecimal.ZERO, "synthetic-free-verified", Instant.EPOCH);
    var physical = new PhysicalAttemptPort.Request(base.operation(),
        new Attempt(base.attempt().id(), 1, base.attempt().target(), zero), base.deadline());
    assertTrue(first.authorize(admitted.claim(), physical, BigDecimal.ZERO));
    first.record(physical.attempt().id(), evidence(PhysicalEvidence.Outcome.VALID,
        new TokenUsage(100, 50, TokenUsage.Quality.REPORTED)));
    first.finish(admitted.claim());
    assertEquals("CONFIRMED", state(physical.operation().id()));
    assertEquals(0, first.balance(account).settledUsd().signum());
    assertEquals("CALCULATED", jdbc.queryForObject(
        "select cost_quality from llm.gateway_economic_entries where attempt_id = ?", String.class, physical.attempt().id()));
    assertEquals(0, jdbc.queryForObject("select cost_usd from llm.ai_call_log where id = ?",
        BigDecimal.class, physical.attempt().id()).signum());
  }

  @Test
  void concurrentRecoveryClosesAnExpiredEnvelopeButNeverRefundsExposedUncertainty() throws Exception {
    var original = costRequest(UUID.randomUUID(), BigDecimal.ONE);
    Instant deadline = Instant.now().plusSeconds(3).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    var request = new ProviderCostLedgerPort.Request(account, original.key(), original.attribution(),
        new ProviderCostLedgerPort.RequestTerms(BigDecimal.ONE, BigDecimal.ZERO, deadline), original.trace());
    var admitted = first.begin(request);
    var base = costAttempt(UUID.randomUUID(), 1);
    var physical = new PhysicalAttemptPort.Request(base.operation(), base.attempt(), deadline);
    first.authorize(admitted.claim(), physical, new BigDecimal("0.4"));
    org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> jdbc.queryForObject(
        "select deadline <= clock_timestamp() from llm.gateway_economic_requests where id = ?",
        Boolean.class, admitted.requestId()));
    race(() -> first.recoverRequests(500), () -> second.recoverRequests(500));
    assertEquals(0, first.balance(account).reservedUsd().compareTo(new BigDecimal("0.4")));
    assertEquals(0, first.balance(account).settledUsd().signum());
    assertEquals("EXPOSED", state(physical.operation().id()));
    assertReason(EconomicFailure.Reason.OPERATION_CLOSED,
        () -> first.authorize(admitted.claim(), costAttempt(UUID.randomUUID(), 1), new BigDecimal("0.1")));
    assertFalse(first.authorize(admitted.claim(), physical, new BigDecimal("0.4")));
    assertNull(first.begin(request).claim());
  }

  @Test
  void financialCommitmentsRemainProtectedWhenNoNewAdmissionsAreMade() {
    var admission = first.begin(costRequest(UUID.randomUUID(), BigDecimal.ONE));
    var physical = costAttempt(UUID.randomUUID(), 1);
    first.authorize(admission.claim(), physical, BigDecimal.ONE);
    first.finish(admission.claim());
    assertThrows(DataAccessException.class, () -> jdbc.update(
        "insert into llm.student_ai_allocation(course_cohort_id,student_id,allocated_usd,source,idempotency_key,created_by)"
            + " values (?,?,0,'ADMIN_POOL',?,?)", course, student, UUID.randomUUID(), TEACHER));
    assertThrows(DataAccessException.class, () -> jdbc.update(
        "insert into llm.course_ai_budget(course_cohort_id,version,total_usd,created_by) values (?,2,0,?)", course, TEACHER));
    assertEquals(0, first.balance(account).reservedUsd().compareTo(BigDecimal.ONE));
    assertThrows(DataAccessException.class, () -> jdbc.update(
        "update llm.gateway_economic_requests set claim_token = ? where id = ?", UUID.randomUUID(), admission.requestId()));
  }

  private ProviderCostLedgerPort.Request costRequest(UUID key, BigDecimal maximum) {
    return new ProviderCostLedgerPort.Request(account,
        new LogicalOperation.Key("synthetic-service", "cost-request", key, "a".repeat(64)),
        new AiCallAttribution(AiCallDomain.TUTOR, course, student),
        new ProviderCostLedgerPort.RequestTerms(maximum, BigDecimal.ZERO, Instant.now().plusSeconds(60)),
        new LogicalOperation.Trace("request", "synthetic-trace"));
  }

  private PhysicalAttemptPort.Request costAttempt(UUID child, int ordinal) {
    var physical = new PhysicalAttemptPort.Operation(child, ModelFunction.TUTOR,
        new AiCallAttribution(AiCallDomain.TUTOR, course, student), new LogicalOperation.Trace("request", "synthetic-trace"));
    return new PhysicalAttemptPort.Request(physical, attempt(ordinal, "synthetic", price()),
        Instant.now().plusSeconds(30).truncatedTo(java.time.temporal.ChronoUnit.MICROS));
  }

  @Test
  void technicallyValidResponseWithUnknownUsageAndPriceConfirmsOnlyExplicitLogicalTerms() {
    var reservation = reserve();
    var attempt = attempt(1, "synthetic", null);
    first.authorize(reservation.claim(), attempt);
    first.record(attempt.id(), evidence(PhysicalEvidence.Outcome.VALID, TokenUsage.unknown()));
    first.confirm(reservation.claim(), attempt.id());
    second.confirm(reservation.claim(), attempt.id());
    assertEquals("CONFIRMED", state(reservation.operationId()));
    assertNull(jdbc.queryForObject("select cost_usd from llm.ai_call_log where id = ?", BigDecimal.class, attempt.id()));
    assertEquals("UNKNOWN", jdbc.queryForObject("select usage_quality from llm.ai_call_log where id = ?", String.class, attempt.id()));
    assertEquals(1, countAttempts(reservation.operationId()));
    assertEquals(1, jdbc.queryForObject("select count(*) from llm.gateway_economic_events"
        + " where operation_id = ? and event_type = 'CONFIRMED'", Integer.class, reservation.operationId()));
  }

  @Test
  void restartedConcurrentRecoveryWorkersReleaseHeldOnlyAndNeverResendOrDoubleAudit() throws Exception {
    var held = first.reserve(operation(UUID.randomUUID(), new BigDecimal("0.25")), Duration.ofMinutes(1));
    var exposedCommand = operation(UUID.randomUUID(), new BigDecimal("0.25"));
    var exposed = first.reserve(exposedCommand, Duration.ofMinutes(1));
    var attempt = attempt(1, "synthetic", null);
    first.authorize(exposed.claim(), attempt);
    expire(held.operationId());
    expire(exposed.operationId());
    var meters = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
    try {
      var one = new ar.edu.utn.frc.tup.piv.llm.application.worker.GatewayEconomicRecoveryWorker(first, first, meters, 100, 1000);
      var two = new ar.edu.utn.frc.tup.piv.llm.application.worker.GatewayEconomicRecoveryWorker(second, second, meters, 100, 1000);
      race(() -> { one.tick(); return "ok"; }, () -> { two.tick(); return "ok"; });
      new ar.edu.utn.frc.tup.piv.llm.application.worker.GatewayEconomicRecoveryWorker(second, second, meters, 100, 1000).tick();
    } finally {
      meters.close();
    }
    assertEquals("RELEASED", state(held.operationId()));
    assertEquals("EXPOSED", state(exposed.operationId()));
    assertEquals(1, countAttempts(exposed.operationId()));
    assertEquals(1, jdbc.queryForObject("select count(*) from llm.gateway_economic_events"
        + " where operation_id = ? and event_type = 'RECOVERY_UNCERTAIN'", Integer.class, exposed.operationId()));
    assertNull(second.reserve(exposedCommand, Duration.ofMinutes(1)).claim());
  }


  @Test
  void creditReadModelKeepsUnknownAttemptsAndLateDebtWithoutCreatingCredit() {
    var admitted = first.begin(costRequest(UUID.randomUUID(), BigDecimal.ONE));
    UUID child = UUID.randomUUID();
    var failed = costAttempt(child, 1);
    first.authorize(admitted.claim(), failed, new BigDecimal("0.4"));
    first.record(failed.attempt().id(), evidence(PhysicalEvidence.Outcome.FAILED,
        new TokenUsage(100, 50, TokenUsage.Quality.REPORTED)));
    var pending = costAttempt(child, 2);
    first.authorize(admitted.claim(), pending, new BigDecimal("0.4"));
    first.record(pending.attempt().id(), evidence(PhysicalEvidence.Outcome.TIMEOUT, TokenUsage.unknown()));
    first.finish(admitted.claim());
    var before = creditQueries().summary(creditAccount(), creditPeriod());
    assertEquals(0, before.finance().balance().settledUsd().compareTo(new BigDecimal("0.2")));
    assertEquals(0, before.finance().balance().reservedUsd().compareTo(new BigDecimal("0.4")));
    assertNull(before.usage().input());
    assertNull(before.usage().output());
    assertEquals(100, before.usage().knownInput());
    assertEquals(2, before.usage().attempts());
    assertEquals(1, before.finance().pending());
    int entries = jdbc.queryForObject("select count(*) from llm.gateway_economic_entries where account_id=?",
        Integer.class, account.id());
    creditQueries().summary(creditAccount(), creditPeriod());
    assertEquals(entries, jdbc.queryForObject("select count(*) from llm.gateway_economic_entries where account_id=?",
        Integer.class, account.id()));
    second.record(pending.attempt().id(), evidence(PhysicalEvidence.Outcome.VALID,
        new TokenUsage(700, 200, TokenUsage.Quality.REPORTED)));
    var after = creditQueries().summary(creditAccount(), creditPeriod());
    assertEquals(0, after.finance().balance().availableUsd().compareTo(new BigDecimal("-0.3")));
    assertEquals(0, after.finance().balance().reservedUsd().signum());
    var history = creditQueries().history(creditHistory(
        CreditHistoryQuery.View.MOVEMENTS, null, 20));
    assertTrue(history.items().stream().anyMatch(row -> row.late() && row.origin().attempt().equals(pending.attempt().id())));
    var reserves = creditQueries().history(creditHistory(
        CreditHistoryQuery.View.RESERVATIONS, null, 20));
    assertEquals(3, reserves.items().size());
    assertTrue(reserves.items().stream().allMatch(row -> row.posted() == null));
  }

  @Test
  void creditAdjustmentsAndCallJoinsNeverMultiplyTokensOrCountRefundTwice() {
    var admitted = first.begin(costRequest(UUID.randomUUID(), BigDecimal.ONE));
    var attempt = costAttempt(UUID.randomUUID(), 1);
    first.authorize(admitted.claim(), attempt, BigDecimal.ONE);
    first.record(attempt.attempt().id(), evidence(PhysicalEvidence.Outcome.VALID,
        new TokenUsage(10, 10, TokenUsage.Quality.ESTIMATED)));
    first.finish(admitted.claim());
    var reported = evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(1, 1, TokenUsage.Quality.REPORTED));
    second.record(attempt.attempt().id(), reported);
    second.record(attempt.attempt().id(), reported);
    var summary = creditQueries().summary(creditAccount(), creditPeriod());
    assertEquals(0, summary.finance().adjustments().compareTo(new BigDecimal("0.027")));
    assertEquals(0, summary.finance().balance().settledUsd().compareTo(new BigDecimal("0.003")));
    assertEquals(1, summary.usage().attempts());
    assertEquals(1L, summary.usage().input());
    var calls = creditCalls().calls(new CreditCallQuery(
        creditPeriod(), Map.of("financial_student_id", student.toString()), null, 20));
    assertEquals(1, calls.items().size());
    assertEquals(2, calls.items().getFirst().link().count());
    assertEquals(0, calls.items().getFirst().link().posted().compareTo(new BigDecimal("0.003")));
    var history = creditQueries().history(creditHistory(
        CreditHistoryQuery.View.MOVEMENTS, null, 20));
    BigDecimal posted = history.items().stream().map(row -> row.posted()).reduce(BigDecimal.ZERO, BigDecimal::add);
    assertEquals(0, posted.compareTo(summary.finance().balance().allocatedUsd()
        .subtract(summary.finance().balance().settledUsd())));
    assertTrue(history.items().stream().anyMatch(row -> "ADJUSTMENT".equals(row.kind()) && row.posted().signum() > 0));
    assertFalse(creditQueries().history(creditHistory(
        CreditHistoryQuery.View.EVENTS, null, 100)).items().isEmpty());
  }

  @Test
  void creditPaginationKeepsAccountScopeAndAllocationDeltasBeforeFiltering() {
    first.topUp(topUp(student, UUID.randomUUID(), new BigDecimal("0.1")));
    first.topUp(topUp(student, UUID.randomUUID(), new BigDecimal("0.2")));
    var view = CreditHistoryQuery.View.MOVEMENTS;
    var page = creditQueries().history(creditHistory(view, null, 1));
    assertEquals(0, page.items().getFirst().posted().compareTo(new BigDecimal("0.2")));
    String cursor = page.nextCursor();
    first.topUp(topUp(student, UUID.randomUUID(), new BigDecimal("0.3")));
    var ids = new HashSet<String>();
    ids.add(page.items().getFirst().id());
    while (cursor != null) {
      var next = creditQueries().history(creditHistory(view, cursor, 1));
      next.items().forEach(row -> assertTrue(ids.add(row.id())));
      cursor = next.nextCursor();
    }
    assertEquals(3, ids.size());
    var foreign = new CreditHistoryQuery(course, UUID.randomUUID(), view, null, new CreditHistoryQuery.Page(page.nextCursor(), 1),
        new CreditHistoryQuery.References(null, null));
    assertThrows(InvalidConsumptionParameterException.class,
        () -> creditQueries().history(foreign));
    assertEquals(0, creditQueries().summary(creditAccount(), creditPeriod()).finance().topUps().compareTo(new BigDecimal("0.6")));
  }

  @Test
  void creditFixedChargeIsLogicalAndReleasedReservationIsNotIncome() {
    var reservation = first.reserve(operation(UUID.randomUUID(), new BigDecimal("0.5")), Duration.ofMinutes(1));
    var target = attempt(1, "synthetic", price());
    first.authorize(reservation.claim(), target);
    first.record(target.id(), evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(3, 4, TokenUsage.Quality.REPORTED)));
    first.confirm(reservation.claim(), target.id());
    var released = first.reserve(operation(UUID.randomUUID(), new BigDecimal("0.1")), Duration.ofMinutes(1));
    first.release(released.claim());
    var summary = creditQueries().summary(creditAccount(), creditPeriod());
    assertEquals(0, summary.finance().balance().settledUsd().compareTo(new BigDecimal("0.5")));
    var calls = creditCalls().calls(new CreditCallQuery(
        creditPeriod(), Map.of("course_cohort_id", course.toString()), null, 20));
    assertEquals("FIXED", calls.items().getFirst().link().mode());
    assertNull(calls.items().getFirst().link().posted());
    var history = creditQueries().history(creditHistory(
        CreditHistoryQuery.View.MOVEMENTS, null, 20));
    assertEquals(2, history.items().size());
    assertTrue(history.items().stream().noneMatch(row -> "TOP_UP".equals(row.kind())));
    var states = creditQueries().history(creditHistory(CreditHistoryQuery.View.RESERVATIONS, null, 20)).items().stream()
        .filter(row -> "FIXED_RESERVATION".equals(row.kind())).map(row -> row.posting().reservationState()).toList();
    assertTrue(states.containsAll(List.of("CONFIRMED", "RELEASED")));
    var courseHistory = courseCreditQueries().history(courseCreditQuery(null, null, CreditHistoryQuery.View.MOVEMENTS, 100));
    assertEquals("tutor", courseHistory.items().stream().filter(row -> "CONSUMPTION".equals(row.movement().kind()))
        .findFirst().orElseThrow().domain());
  }

  @Test
  void studentCreditHistoriesProjectPersistedDomainOncePerFactWithoutInventingOne() {
    var fixed = first.reserve(domainOperation(account, AiCallDomain.EVALUATOR, new BigDecimal("0.2")), Duration.ofMinutes(1));
    var target = attempt(1, "synthetic", price());
    first.authorize(fixed.claim(), target);
    first.record(target.id(), evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(3, 4, TokenUsage.Quality.REPORTED)));
    first.confirm(fixed.claim(), target.id());
    var admitted = first.begin(costRequest(UUID.randomUUID(), new BigDecimal("0.5")));
    var cost = costAttempt(UUID.randomUUID(), 1);
    first.authorize(admitted.claim(), cost, new BigDecimal("0.5"));
    first.record(cost.attempt().id(), evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(10, 10, TokenUsage.Quality.ESTIMATED)));
    first.finish(admitted.claim());
    second.record(cost.attempt().id(), evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(1, 1, TokenUsage.Quality.REPORTED)));
    var other = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, UUID.randomUUID());
    jdbc.update("insert into llm.student_ai_allocation(course_cohort_id,student_id,allocated_usd,source,idempotency_key,created_by)"
        + " values (?,?,1,'ADMIN_POOL',?,?)", course, other.studentId(), UUID.randomUUID(), TEACHER);
    first.open(new AccountOpening(other, Instant.EPOCH, BigDecimal.ZERO, "fixture-domain"));
    var foreign = first.reserve(domainOperation(other, AiCallDomain.RAG, new BigDecimal("0.1")), Duration.ofMinutes(1));
    var foreignTarget = attempt(1, "synthetic", price());
    first.authorize(foreign.claim(), foreignTarget);
    first.record(foreignTarget.id(), evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(2, 2, TokenUsage.Quality.REPORTED)));
    first.confirm(foreign.claim(), foreignTarget.id());

    var movements = creditQueries().history(creditHistory(CreditHistoryQuery.View.MOVEMENTS, null, 100)).items();
    assertEquals(movements.size(), movements.stream().map(CreditReadModel.Movement::id).distinct().count());
    assertEquals(1, movements.stream().filter(row -> row.id().startsWith("fixed:")).count());
    assertEquals(List.of("evaluator"), domainsOf(movements, "fixed:"));
    assertEquals(List.of("tutor"), domainsOf(movements, "entry:"));
    assertTrue(movements.stream().anyMatch(row -> "ADJUSTMENT".equals(row.kind()) && "tutor".equals(row.domain())));
    assertTrue(movements.stream().filter(row -> row.id().startsWith("allocation:")).allMatch(row -> row.domain() == null));
    assertTrue(movements.stream().noneMatch(row -> "rag".equals(row.domain())));
    var reservations = creditQueries().history(creditHistory(CreditHistoryQuery.View.RESERVATIONS, null, 100)).items();
    assertEquals(List.of("tutor"), domainsOf(reservations, "request:"));
    assertEquals(List.of("tutor"), domainsOf(reservations, "retention:"));
    assertEquals(List.of("evaluator"), domainsOf(reservations, "fixed-reserve:"));
    var events = creditQueries().history(creditHistory(CreditHistoryQuery.View.EVENTS, null, 100)).items();
    assertFalse(events.isEmpty());
    assertTrue(events.stream().allMatch(row -> List.of("evaluator", "tutor").contains(row.domain())));

    var professor = courseCreditQueries().history(courseCreditQuery(student, null, CreditHistoryQuery.View.MOVEMENTS, 100)).items();
    assertEquals(movements.size(), professor.size());
    professor.forEach(row -> assertEquals(row.domain(), row.movement().domain(), row.movement().id()));

    var economy = new JdbcCreditEconomyQueries(jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
    var postings = economy.history(new CreditProvenancePort.Scope(organization, course), student);
    assertEquals(jdbc.queryForObject("select count(*) from llm.credit_postings p join llm.credit_lots l on l.id=p.lot_id"
        + " where p.course_cohort_id=? and l.student_id=?", Long.class, course, student), Long.valueOf(postings.size()));
    assertTrue(postings.stream().anyMatch(row -> "evaluator".equals(row.domain())));
    assertTrue(postings.stream().anyMatch(row -> "tutor".equals(row.domain())));
    assertTrue(postings.stream().noneMatch(row -> "rag".equals(row.domain())));
    assertTrue(postings.stream().filter(row -> row.domain() != null)
        .allMatch(row -> List.of("evaluator", "tutor").contains(row.domain())));
    assertTrue(postings.stream().filter(row -> "ALLOCATION".equals(row.dimension()) || "FUNDING".equals(row.dimension()))
        .allMatch(row -> row.domain() == null));
    assertTrue(postings.stream().filter(row -> "CONSUMPTION".equals(row.dimension()) || "RESERVATION".equals(row.dimension()))
        .allMatch(row -> row.domain() != null));
  }

  private static List<String> domainsOf(List<CreditReadModel.Movement> rows, String prefix) {
    return rows.stream().filter(row -> row.id().startsWith(prefix)).map(CreditReadModel.Movement::domain).distinct().toList();
  }

  private LogicalOperation domainOperation(EconomicAccount payer, AiCallDomain domain, BigDecimal amount) {
    return new LogicalOperation(new LogicalOperation.Key("synthetic-service", "domain-op", UUID.randomUUID(), "a".repeat(64)),
        payer, new LogicalOperation.Terms(ModelFunction.TUTOR, "synthetic-v1", amount),
        new LogicalOperation.Trace("request", "synthetic-trace"), new AiCallAttribution(domain, course, payer.studentId()));
  }

  @Test
  void creditReadersDoNotTakeCohortLocksAndSnapshotsRemainCoherentDuringWrites() throws Exception {
    race(() -> {
      var reserved = first.reserve(operation(UUID.randomUUID(), new BigDecimal("0.1")), Duration.ofMinutes(1));
      first.release(reserved.claim());
      return true;
    }, () -> {
      for (int index = 0; index < 5; index++) {
        var b = creditQueries().summary(creditAccount(), creditPeriod()).finance().balance();
        assertEquals(0, b.availableUsd().add(b.historicalDebitUsd()).add(b.settledUsd()).add(b.reservedUsd())
            .compareTo(b.allocatedUsd()));
        var cohort = courseCreditQueries().summary(courseCreditQuery(null, null, CreditHistoryQuery.View.MOVEMENTS, 20))
            .financial().finance().balance();
        assertEquals(0, cohort.availableUsd().add(cohort.historicalDebitUsd()).add(cohort.settledUsd())
            .add(cohort.reservedUsd()).compareTo(cohort.allocatedUsd()));
      }
      return true;
    });
  }

  private JdbcCreditQueryAdapter creditQueries() {
    awaitDatabaseClockPastWrites();
    return clockAware(new JdbcCreditQueryAdapter(new NamedParameterJdbcTemplate(jdbc),
        new DataSourceTransactionManager(jdbc.getDataSource())));
  }

  @Test
  void courseCreditsSeparateInstitutionalPhysicalCostFromStudentChargeAcrossEveryCredentialScope() {
    UUID other = UUID.randomUUID();
    jdbc.update("insert into llm.student_ai_allocation"
        + "(course_cohort_id,student_id,allocated_usd,source,idempotency_key,created_by)"
        + " values (?,?,0.5,'ADMIN_POOL',?,?)", course, other, UUID.randomUUID(), TEACHER);
    var admitted = first.begin(costRequest(UUID.randomUUID(), BigDecimal.ONE));
    var command = costAttempt(UUID.randomUUID(), 1);
    first.authorize(admitted.claim(), command, new BigDecimal("0.1"));
    first.record(command.attempt().id(), evidence(PhysicalEvidence.Outcome.VALID,
        new TokenUsage(10, 10, TokenUsage.Quality.REPORTED)));
    first.finish(admitted.claim());
    observeCourse(AiCallDomain.MODERATION, student, "USER", new TokenUsage(100, 50, TokenUsage.Quality.REPORTED), price());
    observeCourse(AiCallDomain.RAG, other, "COURSE", new TokenUsage(100, null, TokenUsage.Quality.ESTIMATED), null);
    UUID unallocated = UUID.randomUUID();
    observeCourse(AiCallDomain.TUTOR, unallocated, "GLOBAL", new TokenUsage(1, 1, TokenUsage.Quality.REPORTED), price());
    var query = courseCreditQuery(null, null, CreditHistoryQuery.View.MOVEMENTS, 100);
    var report = courseCreditQueries().summary(query);
    assertEquals(2, report.financial().accounts());
    assertEquals(0, report.financial().finance().balance().allocatedUsd().compareTo(new BigDecimal("1.5")));
    assertEquals(0, report.financial().finance().balance().settledUsd().compareTo(new BigDecimal("0.03")));
    assertEquals(4, report.physical().totals().usage().attempts());
    assertNull(report.physical().totals().usage().output());
    assertNull(report.physical().totals().cost());
    assertTrue(report.physical().domains().stream().anyMatch(row -> "moderation".equals(row.key())));
    assertTrue(report.physical().domains().stream().anyMatch(row -> "rag".equals(row.key())));
    var detail = courseCreditQueries().student(courseCreditQuery(student, null, CreditHistoryQuery.View.MOVEMENTS, 100));
    assertEquals(2, detail.physical().totals().usage().attempts());
    assertEquals(0, detail.finance().finance().balance().settledUsd().compareTo(new BigDecimal("0.03")));
    var candidates = courseCreditQueries().students(query);
    assertEquals(3, candidates.items().size());
    var withoutBudget = candidates.items().stream().filter(row -> row.finance().account().student().equals(unallocated))
        .findFirst().orElseThrow();
    assertEquals(0, withoutBudget.finance().finance().balance().allocatedUsd().signum());
    assertEquals(1, withoutBudget.physical().totals().usage().attempts());
    var history = courseCreditQueries().history(query);
    assertTrue(history.items().stream().anyMatch(row -> row.domain() == null));
    assertEquals(1, history.items().stream().filter(row -> "tutor".equals(row.domain())).count());
    assertTrue(history.items().stream().noneMatch(row -> "moderation".equals(row.domain())));
    assertEquals(0, courseCreditQueries().history(courseCreditQuery(null, null,
        CreditHistoryQuery.View.RESERVATIONS, 100)).items().getFirst().movement().held().signum());
    var reservations = courseCreditQueries().history(courseCreditQuery(null, null, CreditHistoryQuery.View.RESERVATIONS, 100));
    assertTrue(reservations.items().stream().anyMatch(row -> "CLOSED".equals(row.movement().posting().reservationState())));
    assertTrue(reservations.items().stream().anyMatch(row ->
        "NO_RETAINED_BALANCE".equals(row.movement().posting().reservationState())));
  }

  @Test
  void courseAggregatesCanonicalFractionsBeforeConversionAndPaginatesWithoutCrossAccountDuplication() {
    for (int index = 0; index < 3; index++) {
      var other = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, UUID.randomUUID());
      jdbc.update("insert into llm.student_ai_allocation"
          + "(course_cohort_id,student_id,allocated_usd,source,idempotency_key,created_by)"
          + " values (?,?,0.0001,'ADMIN_POOL',?,?)", course, other.studentId(), UUID.randomUUID(), TEACHER);
      first.open(new AccountOpening(other, Instant.EPOCH, BigDecimal.ZERO, "fixture-credits"));
      var attribution = new AiCallAttribution(AiCallDomain.TUTOR, course, other.studentId());
      var trace = new LogicalOperation.Trace("request", "trace");
      var terms = new ProviderCostLedgerPort.RequestTerms(new BigDecimal("0.0001"), BigDecimal.ZERO, Instant.now().plusSeconds(60));
      var request = new ProviderCostLedgerPort.Request(other,
          new LogicalOperation.Key("synthetic-service", "credit-fractions", UUID.randomUUID(), "a".repeat(64)),
          attribution, terms, trace);
      var admitted = first.begin(request);
      var snapshot = new PriceSnapshot(new BigDecimal("0.052"), new BigDecimal("0.052"), "fixture", Instant.EPOCH);
      var attempt = attempt(1, "synthetic", snapshot);
      var command = new PhysicalAttemptPort.Request(new PhysicalAttemptPort.Operation(UUID.randomUUID(), ModelFunction.TUTOR,
          attribution, trace), attempt, Instant.now().plusSeconds(30));
      first.authorize(admitted.claim(), command, new BigDecimal("0.0001"));
      first.finish(admitted.claim());
      first.record(attempt.id(), evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(1, 1, TokenUsage.Quality.REPORTED)));
    }
    var query = courseCreditQuery(null, null, CreditHistoryQuery.View.MOVEMENTS, 1);
    var report = courseCreditQueries().summary(query);
    assertEquals(0, report.financial().debt().compareTo(new BigDecimal("0.000012")));
    assertTrue(report.financial().finance().balance().availableUsd().signum() > 0);
    var mapper = new ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits.CourseCreditResponseMapper(
        new ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits.CreditResponseMapper(
            new ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings(null, null, null, null, null)));
    var projected = mapper.summary(report, query);
    assertEquals("31", projected.financial().balance().get("consumed").credits());
    assertEquals("31.200", projected.financial().balance().get("consumed").exactCredits());
    assertEquals("2", projected.financial().balance().get("debt").credits());
    var ids = new HashSet<String>();
    String cursor = null;
    do {
      var page = courseCreditQueries().history(courseCreditQuery(null, cursor, CreditHistoryQuery.View.MOVEMENTS, 1));
      page.items().forEach(row -> assertTrue(ids.add(row.movement().id())));
      cursor = page.nextCursor();
    } while (cursor != null);
    assertEquals(7, ids.size());
  }

  @Test
  void platformMatchesTwoCohortsWithDebtAndPendingPhysicalActivity() {
    var admitted = first.begin(costRequest(UUID.randomUUID(), BigDecimal.ONE));
    UUID child = UUID.randomUUID();
    var charged = costAttempt(child, 1);
    first.authorize(admitted.claim(), charged, new BigDecimal("0.4"));
    first.record(charged.attempt().id(), evidence(PhysicalEvidence.Outcome.FAILED,
        new TokenUsage(100, 50, TokenUsage.Quality.REPORTED)));
    var late = costAttempt(child, 2);
    first.authorize(admitted.claim(), late, new BigDecimal("0.4"));
    first.record(late.attempt().id(), evidence(PhysicalEvidence.Outcome.TIMEOUT, TokenUsage.unknown()));
    var pending = costAttempt(child, 3);
    first.authorize(admitted.claim(), pending, new BigDecimal("0.4"));
    first.record(pending.attempt().id(), evidence(PhysicalEvidence.Outcome.TIMEOUT, TokenUsage.unknown()));
    first.finish(admitted.claim());
    first.record(late.attempt().id(), evidence(PhysicalEvidence.Outcome.VALID,
        new TokenUsage(700, 200, TokenUsage.Quality.REPORTED)));

    UUID otherCourse = UUID.randomUUID();
    UUID otherStudent = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?)", otherCourse, organization);
    jdbc.update("insert into llm.student_ai_allocation"
        + "(course_cohort_id,student_id,allocated_usd,source,idempotency_key,created_by)"
        + " values (?,?,0.5,'ADMIN_POOL',?,?)", otherCourse, otherStudent, UUID.randomUUID(), TEACHER);
    jdbc.update("insert into llm.ai_call_log(occurred_at,function_key,provider,model,domain,input_tokens,output_tokens,"
        + "cost_usd,latency_ms,outcome,attempts,organization_id) values "
        + "(clock_timestamp(),'SOCIAL_MODERATION','fake','fixture','moderation',20,1,0.02,1,'OK',1,?)", organization);
    var query = courseCreditQuery(null, null, CreditHistoryQuery.View.MOVEMENTS, 100);
    var otherQuery = new CourseCreditQuery(otherCourse, null, creditPeriod(), Granularity.DAY,
        CreditHistoryQuery.View.MOVEMENTS, new CreditHistoryQuery.Page(null, 100));
    var adapter = courseCreditQueries();
    var one = adapter.summary(query);
    var two = adapter.summary(otherQuery);
    var platform = adapter.platformSummary(new ar.edu.utn.frc.tup.piv.llm.domain.consumption.PlatformCreditQuery(
        creditPeriod(), Granularity.DAY));
    var actual = platform.summary().financial();
    var left = one.financial();
    var right = two.financial();
    assertEquals(left.accounts() + right.accounts(), actual.accounts());
    assertSum(left.debt(), right.debt(), actual.debt());
    assertSum(left.shortfall(), right.shortfall(), actual.shortfall());
    assertTrue(actual.debt().signum() > 0);
    assertTrue(actual.shortfall().signum() > 0);
    var a = actual.finance();
    var l = left.finance();
    var r = right.finance();
    assertSum(l.balance().allocatedUsd(), r.balance().allocatedUsd(), a.balance().allocatedUsd());
    assertSum(l.balance().historicalDebitUsd(), r.balance().historicalDebitUsd(), a.balance().historicalDebitUsd());
    assertSum(l.balance().settledUsd(), r.balance().settledUsd(), a.balance().settledUsd());
    assertSum(l.balance().reservedUsd(), r.balance().reservedUsd(), a.balance().reservedUsd());
    assertSum(l.balance().availableUsd(), r.balance().availableUsd(), a.balance().availableUsd());
    assertSum(l.topUps(), r.topUps(), a.topUps());
    assertSum(l.adjustments(), r.adjustments(), a.adjustments());
    assertEquals(l.estimated() || r.estimated(), a.estimated());
    assertEquals(l.partial() || r.partial(), a.partial());
    assertEquals(l.pending() + r.pending(), a.pending());
    assertTrue(a.pending() > 0);
    var all = platform.summary().physical().totals();
    var without = platform.withoutCohort();
    assertEquals(one.physical().totals().usage().attempts() + two.physical().totals().usage().attempts(),
        all.usage().attempts() - without.usage().attempts());
    assertEquals(one.physical().totals().usage().knownInput() + two.physical().totals().usage().knownInput(),
        all.usage().knownInput() - without.usage().knownInput());
    assertEquals(one.physical().totals().usage().knownOutput() + two.physical().totals().usage().knownOutput(),
        all.usage().knownOutput() - without.usage().knownOutput());
    assertSum(one.physical().totals().knownCost(), two.physical().totals().knownCost(),
        all.knownCost().subtract(without.knownCost()));
    var firstStats = one.physical().totals();
    var secondStats = two.physical().totals();
    assertEquals(firstStats.reportedAttempts() + secondStats.reportedAttempts(),
        all.reportedAttempts() - without.reportedAttempts());
    assertEquals(firstStats.estimatedCosts() + secondStats.estimatedCosts(),
        all.estimatedCosts() - without.estimatedCosts());
    assertEquals(firstStats.unknownCosts() + secondStats.unknownCosts(),
        all.unknownCosts() - without.unknownCosts());
    assertEquals(firstStats.usage().partial() + secondStats.usage().partial(),
        all.usage().partial() - without.usage().partial());
    assertEquals(firstStats.usage().unknown() + secondStats.usage().unknown(),
        all.usage().unknown() - without.usage().unknown());
    assertEquals(firstStats.usage().pending() + secondStats.usage().pending(),
        all.usage().pending() - without.usage().pending());
    assertEquals(firstStats.usage().estimates() || secondStats.usage().estimates() || without.usage().estimates(),
        all.usage().estimates());
    assertEquals(firstStats.usage().legacy() || secondStats.usage().legacy() || without.usage().legacy(),
        all.usage().legacy());
    assertNull(firstStats.usage().input());
    assertNull(all.usage().input());
    assertNull(firstStats.usage().output());
    assertNull(all.usage().output());
    assertNull(firstStats.cost());
    assertNull(all.cost());
  }

  private static void assertSum(BigDecimal left, BigDecimal right, BigDecimal actual) {
    assertEquals(0, left.add(right).compareTo(actual));
  }


  private JdbcCourseCreditQueryAdapter courseCreditQueries() {
    return clockAware(new JdbcCourseCreditQueryAdapter(new NamedParameterJdbcTemplate(jdbc), creditQueries(),
        new DataSourceTransactionManager(jdbc.getDataSource()), organizationScope));
  }

  private CourseCreditQuery courseCreditQuery(UUID learner, String cursor, CreditHistoryQuery.View view, int limit) {
    return new CourseCreditQuery(course, learner, creditPeriod(), Granularity.DAY, view, new CreditHistoryQuery.Page(cursor, limit));
  }

  private void observeCourse(AiCallDomain domain, UUID learner, String scope, TokenUsage usage, PriceSnapshot snapshot) {
    var operation = new PhysicalAttemptPort.Operation(UUID.randomUUID(), ModelFunction.TUTOR,
        new AiCallAttribution(domain, course, learner), new LogicalOperation.Trace("request", "trace"));
    var target = new Target("synthetic", "model", UUID.randomUUID(), new CredentialAttribution(UUID.randomUUID(), scope));
    var attempt = new Attempt(UUID.randomUUID(), 1, target, snapshot);
    first.prepare(new PhysicalAttemptPort.Request(operation, attempt, Instant.now().plusSeconds(30)));
    first.record(attempt.id(), evidence(PhysicalEvidence.Outcome.VALID, usage));
  }

  @Test
  void creditIncreasedEstimateIsASingleNegativeAdjustmentAndHistoricalOpeningStaysConsolidated() {
    var admitted = first.begin(costRequest(UUID.randomUUID(), BigDecimal.ONE));
    var attempt = costAttempt(UUID.randomUUID(), 1);
    first.authorize(admitted.claim(), attempt, BigDecimal.ONE);
    first.record(attempt.attempt().id(), evidence(PhysicalEvidence.Outcome.VALID,
        new TokenUsage(1, 1, TokenUsage.Quality.ESTIMATED)));
    first.finish(admitted.claim());
    var finalEvidence = evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(10, 10, TokenUsage.Quality.REPORTED));
    second.record(attempt.attempt().id(), finalEvidence);
    second.record(attempt.attempt().id(), finalEvidence);
    var summary = creditQueries().summary(creditAccount(), creditPeriod());
    assertEquals(0, summary.finance().adjustments().compareTo(new BigDecimal("-0.027")));
    assertEquals(0, summary.finance().balance().settledUsd().compareTo(new BigDecimal("0.030")));
    var adjustments = creditQueries().history(creditHistory(CreditHistoryQuery.View.MOVEMENTS, null, 20)).items()
        .stream().filter(row -> "ADJUSTMENT".equals(row.kind())).toList();
    assertEquals(1, adjustments.size());
    assertEquals(0, adjustments.getFirst().posted().compareTo(new BigDecimal("-0.027")));
    var other = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, UUID.randomUUID());
    first.open(new AccountOpening(other, Instant.EPOCH, new BigDecimal("0.2"), "fixture-cutover"));
    var opening = creditQueries().history(new CreditHistoryQuery(course, other.studentId(), CreditHistoryQuery.View.MOVEMENTS, null,
        new CreditHistoryQuery.Page(null, 20), new CreditHistoryQuery.References(null, null)));
    assertEquals(1, opening.items().size());
    assertEquals("HISTORICAL_CONSUMPTION", opening.items().getFirst().kind());
    assertEquals(0, opening.items().getFirst().posted().compareTo(new BigDecimal("-0.2")));
  }

  @Test
  void physicalCreditPagesKeepStableOrderAndSeparateFinancialFiltersAndOperationReferences() {
    var admitted = first.begin(costRequest(UUID.randomUUID(), BigDecimal.ONE));
    UUID child = UUID.randomUUID();
    for (int ordinal = 1; ordinal <= 3; ordinal++) {
      var command = costAttempt(child, ordinal);
      first.authorize(admitted.claim(), command, new BigDecimal("0.01"));
      first.record(command.attempt().id(), evidence(PhysicalEvidence.Outcome.FAILED,
          new TokenUsage(1, 1, TokenUsage.Quality.REPORTED)));
    }
    var filters = Map.of("financial_student_id", student.toString(), "operation_id", child.toString());
    var page = creditCalls().calls(new CreditCallQuery(creditPeriod(), filters, null, 1));
    assertEquals(1, page.items().size());
    assertEquals(child, page.items().getFirst().origin().operation());
    assertNotNull(page.items().getFirst().price().input());
    var seen = new HashSet<UUID>();
    seen.add(page.items().getFirst().id());
    String cursor = page.nextCursor();
    while (cursor != null) {
      var next = creditCalls().calls(new CreditCallQuery(creditPeriod(), filters, cursor, 1));
      next.items().forEach(row -> assertTrue(seen.add(row.id())));
      cursor = next.nextCursor();
    }
    assertEquals(3, seen.size());
    assertThrows(InvalidConsumptionParameterException.class, () -> creditCalls().calls(new CreditCallQuery(creditPeriod(),
        Map.of("financial_student_id", UUID.randomUUID().toString()), page.nextCursor(), 1)));
    var restricted = new CreditHistoryQuery(course, student, CreditHistoryQuery.View.MOVEMENTS, null,
        new CreditHistoryQuery.Page(null, 100), new CreditHistoryQuery.References(page.items().getFirst().id(), child));
    assertEquals(1, creditQueries().history(restricted).items().size());
    first.finish(admitted.claim());
  }

  private JdbcCreditCallQueryAdapter creditCalls() {
    awaitDatabaseClockPastWrites();
    return clockAware(new JdbcCreditCallQueryAdapter(
        new NamedParameterJdbcTemplate(jdbc),
        new DataSourceTransactionManager(jdbc.getDataSource()),
        organizationScope));
  }

  private CreditReadModel.Account creditAccount() {
    return new CreditReadModel.Account(course, student);
  }

  private ConsumptionFilter creditPeriod() {
    var today = LocalDate.now(ZoneOffset.UTC);
    return new ConsumptionFilter(today.withDayOfMonth(1), today, true);
  }

  private CreditHistoryQuery creditHistory(
      CreditHistoryQuery.View view, String cursor, int limit) {
    return new CreditHistoryQuery(course, student, view, null, new CreditHistoryQuery.Page(cursor, limit),
        new CreditHistoryQuery.References(null, null));
  }

  private Reservation reserve() {
    return first.reserve(operation(UUID.randomUUID(), BigDecimal.ONE), Duration.ofMinutes(1));
  }

  private LogicalOperation operation(UUID key, BigDecimal amount) {
    return operationFor(account, key, amount);
  }

  private LogicalOperation operationFor(EconomicAccount payer, UUID key, BigDecimal amount) {
    return new LogicalOperation(new LogicalOperation.Key("synthetic-service", "synthetic-op", key, "a".repeat(64)),
        payer, new LogicalOperation.Terms(ModelFunction.TUTOR, "synthetic-v1", amount), new LogicalOperation.Trace("request",
        "synthetic-trace"),
        new AiCallAttribution(AiCallDomain.TUTOR, course, student));
  }

  private LogicalOperation operationFor(Reservation reservation) {
    UUID key = jdbc.queryForObject("select idempotency_key from llm.gateway_economic_operations where id = ?",
        UUID.class, reservation.operationId());
    return operation(key, BigDecimal.ONE);
  }

  private Attempt attempt(int ordinal, String provider, PriceSnapshot price) {
    return new Attempt(UUID.randomUUID(), ordinal, new Target(provider, "synthetic-model", UUID.randomUUID()), price);
  }

  private PriceSnapshot price() {
    return new PriceSnapshot(BigDecimal.ONE, new BigDecimal("2"), "synthetic-v1", Instant.EPOCH);
  }

  private PhysicalEvidence evidence(PhysicalEvidence.Outcome outcome, TokenUsage usage) {
    return new PhysicalEvidence(outcome, usage, 10);
  }

  // Margen amplio: el reloj de Postgres puede retroceder ~2 s (VM de Docker en WSL2); un lease vencido sigue vencido.
  private void expire(UUID id) {
    jdbc.update("update llm.gateway_economic_operations set lease_expires_at = clock_timestamp() - interval '1 minute' where id = ?", id);
  }

  // Las lecturas usan statement_timestamp() como marca de agua: si el reloj de Postgres retrocede
  // (VM de Docker en WSL2), una fila recién escrita o la marca de la página anterior quedan "en el
  // futuro". Esperamos a que el reloj las alcance; con un reloj monótono no hay espera.
  private void awaitDatabaseClockPastWrites() {
    org.awaitility.Awaitility.await().pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(50))
        .atMost(Duration.ofSeconds(10)).until(() -> Boolean.TRUE.equals(jdbc.queryForObject(
            "select clock_timestamp() > coalesce(greatest(?::timestamptz,"
                + "(select max(created_at) from llm.student_ai_allocation),"
                + "(select max(created_at) from llm.gateway_economic_accounts),"
                + "(select max(greatest(created_at, updated_at)) from llm.gateway_economic_operations),"
                + "(select max(occurred_at) from llm.gateway_economic_events),"
                + "(select max(created_at) from llm.gateway_economic_requests),"
                + "(select max(created_at) from llm.gateway_economic_entries),"
                + "(select max(occurred_at) from llm.ai_call_log)), '-infinity'::timestamptz)", Boolean.class,
            java.sql.Timestamp.from(readClock.get()))));
  }

  // Después de cada lectura anota el reloj de Postgres: la próxima página exige marca <= ahora.
  private <T> T clockAware(T adapter) {
    @SuppressWarnings("unchecked")
    Class<T> type = (Class<T>) adapter.getClass();
    return org.mockito.Mockito.mock(type, org.mockito.Mockito.withSettings().spiedInstance(adapter)
        .defaultAnswer(invocation -> {
          try {
            return invocation.callRealMethod();
          } finally {
            Instant seen = jdbc.queryForObject("select clock_timestamp()", java.sql.Timestamp.class).toInstant();
            readClock.accumulateAndGet(seen, (left, right) -> left.isAfter(right) ? left : right);
          }
        }));
  }

  private String state(UUID id) {
    return jdbc.queryForObject("select state from llm.gateway_economic_operations where id = ?", String.class, id);
  }

  private int countAttempts(UUID id) {
    return jdbc.queryForObject("select count(*) from llm.ai_call_log where economic_operation_id = ?", Integer.class, id);
  }

  private int countOperations() {
    return jdbc.queryForObject("select count(*) from llm.gateway_economic_operations o"
        + " join llm.gateway_economic_accounts a on a.id = o.account_id where a.course_cohort_id = ?", Integer.class, course);
  }

  private String reserveOrReason(EconomicLedgerPort ledger, LogicalOperation command) {
    try {
      ledger.reserve(command, Duration.ofMinutes(1));
      return "RESERVED";
    } catch (EconomicFailure failure) {
      return failure.reason().name();
    }
  }

  private static void assertReason(EconomicFailure.Reason reason, org.junit.jupiter.api.function.Executable action) {
    assertEquals(reason, assertThrows(EconomicFailure.class, action).reason());
  }

  private static <T> List<T> race(Callable<T> firstAction, Callable<T> secondAction) throws Exception {
    var ready = new CountDownLatch(2);
    var go = new CountDownLatch(1);
    try (var executor = Executors.newFixedThreadPool(2)) {
      Callable<T> first = () -> {
        ready.countDown();
        assertTrue(go.await(10, TimeUnit.SECONDS));
        return firstAction.call();
      };
      Callable<T> second = () -> {
        ready.countDown();
        assertTrue(go.await(10, TimeUnit.SECONDS));
        return secondAction.call();
      };
      var a = executor.submit(first);
      var b = executor.submit(second);
      assertTrue(ready.await(10, TimeUnit.SECONDS));
      go.countDown();
      return List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
    }
  }
}
