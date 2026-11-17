package ar.edu.utn.frc.tup.piv.llm.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.AiConsumptionExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.IndividualBudgetController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.OrganizationAdministration;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ExposureResolutionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.IndividualBudgetService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings;
import java.util.Set;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.JdbcEconomicLedgerAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.AccountOpening;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Attempt;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Target;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ExposureResolutionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.worker.GatewayEconomicRecoveryWorker;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PriceSnapshot;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.TokenUsage;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Retenciones PROVIDER_COST que quedan EXPOSED sin usage tras un timeout, y su resolución
 * administrativa como pérdida institucional. PostgreSQL/Flyway reales (incluye V234) y dos adapters
 * con conexiones independientes; sin proveedores. */
class ProviderCostExposureResolutionIT {
  private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
      DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
  private static final UUID TEACHER = UUID.fromString("10000000-0000-4000-8000-000000000001");
  private static final UUID ADMIN = UUID.fromString("20000000-0000-4000-8000-000000000002");
  private static final BigDecimal MODERATOR_MAX = new BigDecimal("0.4");
  private static final BigDecimal TUTOR_MAX = new BigDecimal("0.3");
  private static final int RACE_ROUNDS = 6;
  // Peor caso de la carrera: la evidencia gana todas las rondas y cada una debita a lo sumo
  // la reserva del Moderator; con una reserva más de margen el saldo nunca decide el resultado.
  private static final BigDecimal ALLOCATED_USD = MODERATOR_MAX.multiply(BigDecimal.valueOf(RACE_ROUNDS + 1L));
  private JdbcTemplate jdbc;
  private UUID course;
  private UUID organization;
  private UUID student;
  private EconomicAccount account;
  private JdbcEconomicLedgerAdapter first;
  private JdbcEconomicLedgerAdapter second;
  private OrganizationScopeContext.Binding organizationBinding;

  @BeforeAll
  static void migrateIsolatedDatabase() {
    POSTGRES.start();
    Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001"))
        .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true).load().migrate();
  }

  @AfterAll
  static void stopIsolatedDatabase() {
    POSTGRES.stop();
  }

  @BeforeEach
  void economicFixture() {
    jdbc = new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    course = UUID.randomUUID();
    organization = UUID.randomUUID();
    student = UUID.randomUUID();
    organizationBinding = new OrganizationScopeContext().bindOrganization(organization);
    account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    first = adapter(jdbc);
    second = adapter(new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
        POSTGRES.getPassword())));
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?)", course, organization);
    jdbc.update("insert into llm.course_ai_budget(course_cohort_id,version,total_usd,created_by) values (?,1,10,?)", course, TEACHER);
    jdbc.update("insert into llm.student_ai_allocation"
        + "(course_cohort_id,student_id,allocated_usd,source,idempotency_key,created_by,created_at)"
        + " values (?,?,?,'ADMIN_POOL',?,?,clock_timestamp())", course, student, ALLOCATED_USD, UUID.randomUUID(), TEACHER);
    first.open(new AccountOpening(account, Instant.EPOCH, BigDecimal.ZERO, "synthetic-opening"));
    jdbc.queryForObject("select llm.credit_import_cohort(?,?,?,'exposure-it','00-11111111111111111111111111111111-1111111111111111-01')",
        Object.class, course, organization, "exposure-it-checkpoint");
  }

  @AfterEach
  void clearOrganizationScope() {
    releaseThreadOrganization();
  }

  // ---------------------------------------------------------------- el problema confirmado

  @Test
  void timeoutWithoutUsageStaysExposedObservedAndRecoveryNeverReleasesIt() {
    var timedOut = moderatorTimeout();
    assertEquals("EXPOSED", state(timedOut.operation()));
    assertEquals("OBSERVED", attemptState(timedOut.attempt()));
    assertNull(jdbc.queryForObject("select input_tokens from llm.ai_call_log where id = ?", Integer.class, timedOut.attempt()));
    assertEquals(0, reserved().compareTo(MODERATOR_MAX));
    var meters = new SimpleMeterRegistry();
    try {
      new GatewayEconomicRecoveryWorker(first, first, meters, 100, 1000).tick();
      new GatewayEconomicRecoveryWorker(second, second, meters, 100, 1000).tick();
    } finally {
      meters.close();
    }
    assertEquals("EXPOSED", state(timedOut.operation()));
    assertEquals(0, reserved().compareTo(MODERATOR_MAX));
    assertEquals(0, settled().signum());
  }

  // ---------------------------------------------------------------- resolución administrativa

  @Test
  void administrativeResolutionReleasesTheHoldWithoutInventingConsumptionAndKeepsTheUncertainty() {
    var timedOut = moderatorTimeout();
    var resolution = first.resolveExposure(command(timedOut.operation(), UUID.randomUUID(), "Timeout del clasificador"));
    assertFalse(resolution.replay());
    assertEquals(ExposureResolutionPort.INSTITUTIONAL_LOSS, resolution.decision());
    assertEquals(0, resolution.releasedUsd().compareTo(MODERATOR_MAX));
    assertEquals(ADMIN, resolution.authorship().actorUserId());
    assertEquals("RELEASED", state(timedOut.operation()));
    assertEquals("institutional-loss:" + resolution.id(), jdbc.queryForObject(
        "select resolution_reference from llm.gateway_economic_operations where id = ?", String.class, timedOut.operation()));
    assertEquals(0, reserved().signum());
    assertEquals(0, settled().signum());
    assertEquals(0, entries(timedOut.attempt()));
    // La incertidumbre física del intento se conserva intacta.
    assertEquals("OBSERVED", attemptState(timedOut.attempt()));
    assertEquals("TIMEOUT", jdbc.queryForObject("select outcome from llm.ai_call_log where id = ?", String.class, timedOut.attempt()));
    assertEquals("UNKNOWN", jdbc.queryForObject("select usage_quality from llm.ai_call_log where id = ?", String.class, timedOut.attempt()));
    assertEquals(0, jdbc.queryForObject("select reserved_usd from llm.gateway_economic_attempt_balances where attempt_id = ?",
        BigDecimal.class, timedOut.attempt()).compareTo(MODERATOR_MAX));
    // Auditoría: decisión inmutable y eventos de la operación.
    assertEquals(1, events(timedOut.operation(), "INSTITUTIONAL_LOSS_RESOLVED"));
    assertEquals(1, events(timedOut.operation(), "RELEASED"));
    assertEquals("Timeout del clasificador", jdbc.queryForObject(
        "select reason from llm.gateway_economic_exposure_resolutions where id = ?", String.class, resolution.id()));
    assertThrows(DataAccessException.class, () -> jdbc.update(
        "update llm.gateway_economic_exposure_resolutions set reason = 'otra' where id = ?", resolution.id()));
    assertThrows(DataAccessException.class, () -> jdbc.update(
        "delete from llm.gateway_economic_exposure_resolutions where id = ?", resolution.id()));
    // TRACKING: la proyección de lotes sigue al ledger canónico.
    trackingMatches();
    assertEquals(0, lotReserved().signum());
    assertEquals(0, lotConsumed().signum());
    // Sin asiento en entries (solo registran consumo), la vista canónica cierra:
    // el intento ya no reserva ni consume nada.
    var fact = jdbc.queryForMap("select consumption_usd, reservation_usd from llm.credit_canonical_facts"
        + " where reference_type = 'ATTEMPT' and reference_id = ?", timedOut.attempt());
    assertEquals(0, ((BigDecimal) fact.get("consumption_usd")).signum());
    assertEquals(0, ((BigDecimal) fact.get("reservation_usd")).signum());
  }

  @Test
  void resolutionPreservesDebitsAlreadySettledInTheSameRequest() {
    var admission = first.begin(costRequest(MODERATOR_MAX.add(TUTOR_MAX)));
    var moderator = costAttempt(ModelFunction.MODERATOR, 1);
    assertTrue(first.authorize(admission.claim(), moderator, MODERATOR_MAX));
    first.record(moderator.attempt().id(), evidence(PhysicalEvidence.Outcome.TIMEOUT, TokenUsage.unknown()));
    var tutor = costAttempt(ModelFunction.TUTOR, 1);
    assertTrue(first.authorize(admission.claim(), tutor, TUTOR_MAX));
    first.record(tutor.attempt().id(), evidence(PhysicalEvidence.Outcome.VALID,
        new TokenUsage(100, 50, TokenUsage.Quality.REPORTED)));
    first.finish(admission.claim());
    BigDecimal tutorCost = new BigDecimal("0.2");
    assertEquals("CONFIRMED", state(tutor.operation().id()));
    assertEquals(0, settled().compareTo(tutorCost));
    expire(moderator.operation().id());

    first.resolveExposure(command(moderator.operation().id(), UUID.randomUUID(), "Moderator sin usage"));

    assertEquals("CONFIRMED", state(tutor.operation().id()));
    assertEquals(0, settled().compareTo(tutorCost));
    assertEquals(0, reserved().signum());
    assertEquals(1, entries(tutor.attempt().id()));
    trackingMatches();
    assertEquals(0, lotConsumed().compareTo(tutorCost));
  }

  @Test
  void managedCohortKeepsCanonicalProvenanceAfterTheResolution() {
    jdbc.update("update llm.credit_economy_cohorts set mode='MANAGED',transition_reference='approved-managed-test'"
        + " where course_cohort_id=?", course);
    var timedOut = moderatorTimeout();
    first.resolveExposure(command(timedOut.operation(), UUID.randomUUID(), "Timeout en cohorte gestionada"));
    assertEquals(0, reserved().signum());
    assertTrue(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)",
        Boolean.class, course, course));
  }

  // ---------------------------------------------------------------- idempotencia y concurrencia

  @Test
  void sameKeyReplaysAndAnotherCommandWithTheSameKeyConflicts() {
    var timedOut = moderatorTimeout();
    UUID key = UUID.randomUUID();
    var original = first.resolveExposure(command(timedOut.operation(), key, "Timeout"));
    var replay = second.resolveExposure(command(timedOut.operation(), key, "Timeout"));
    assertTrue(replay.replay());
    assertEquals(original.id(), replay.id());
    assertEquals(1, resolutions(timedOut.operation()));
    assertEquals(1, events(timedOut.operation(), "RELEASED"));
    assertReason(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT,
        () -> first.resolveExposure(command(timedOut.operation(), key, "Otro motivo")));
    // La misma clave desde otra organización o cohorte no revela que existe.
    var decision = new ExposureResolutionPort.Decision("Timeout", "TICKET-G03-1", key);
    assertReason(EconomicFailure.Reason.MISSING_CONFIGURATION, () -> first.resolveExposure(
        new ExposureResolutionPort.Command(UUID.randomUUID(), course, timedOut.operation(), 1, decision, actor())));
    assertReason(EconomicFailure.Reason.MISSING_CONFIGURATION, () -> first.resolveExposure(
        new ExposureResolutionPort.Command(organization, UUID.randomUUID(), timedOut.operation(), 1, decision, actor())));
  }

  @Test
  void withoutAuditOrItsSerializerNothingIsReleased() {
    var timedOut = moderatorTimeout();
    var manager = new DataSourceTransactionManager(jdbc.getDataSource());
    var withoutAudit = new JdbcEconomicLedgerAdapter(jdbc, manager);
    var withoutMapper = new JdbcEconomicLedgerAdapter(jdbc, manager, new AuditRepository(jdbc));
    assertReason(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE,
        () -> withoutAudit.resolveExposure(command(timedOut.operation(), UUID.randomUUID(), "Sin auditoría")));
    assertReason(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE,
        () -> withoutMapper.resolveExposure(command(timedOut.operation(), UUID.randomUUID(), "Sin serializador")));
    assertEquals(0, resolutions(timedOut.operation()));
    assertEquals("EXPOSED", state(timedOut.operation()));
    assertEquals(0, reserved().compareTo(MODERATOR_MAX));
  }

  @Test
  void aSecondResolutionWithAnotherKeyIsRejectedAndNeverReleasesTwice() {
    var timedOut = moderatorTimeout();
    first.resolveExposure(command(timedOut.operation(), UUID.randomUUID(), "Timeout"));
    assertReason(EconomicFailure.Reason.OPERATION_CLOSED,
        () -> second.resolveExposure(command(timedOut.operation(), UUID.randomUUID(), "Timeout")));
    assertEquals(1, resolutions(timedOut.operation()));
    assertEquals(0, reserved().signum());
  }

  @Test
  void concurrentResolutionsFromTwoInstancesResolveExactlyOnce() throws Exception {
    var timedOut = moderatorTimeout();
    var outcomes = race(() -> outcome(first, command(timedOut.operation(), UUID.randomUUID(), "Timeout A")),
        () -> outcome(second, command(timedOut.operation(), UUID.randomUUID(), "Timeout B")));
    assertEquals(1, outcomes.stream().filter("RESOLVED"::equals).count());
    assertEquals(1, outcomes.stream().filter("OPERATION_CLOSED"::equals).count());
    assertEquals(1, resolutions(timedOut.operation()));
    assertEquals(1, events(timedOut.operation(), "RELEASED"));
    assertEquals(0, reserved().signum());
    trackingMatches();
  }

  // ---------------------------------------------------------------- precondiciones

  @Test
  void anOpenRequestOrALiveLeaseIsStillInFlight() {
    var admission = first.begin(costRequest(MODERATOR_MAX));
    var moderator = costAttempt(ModelFunction.MODERATOR, 1);
    first.authorize(admission.claim(), moderator, MODERATOR_MAX);
    first.record(moderator.attempt().id(), evidence(PhysicalEvidence.Outcome.TIMEOUT, TokenUsage.unknown()));
    UUID operation = moderator.operation().id();
    // Lease vigente.
    assertReason(EconomicFailure.Reason.ATTEMPT_IN_FLIGHT, () -> first.resolveExposure(command(operation, UUID.randomUUID(), "x")));
    // Lease vencido pero request todavía abierta.
    expire(operation);
    assertReason(EconomicFailure.Reason.ATTEMPT_IN_FLIGHT, () -> first.resolveExposure(command(operation, UUID.randomUUID(), "x")));
    first.finish(admission.claim());
    first.resolveExposure(command(operation, UUID.randomUUID(), "x"));
    assertEquals("RELEASED", state(operation));
  }

  @Test
  void anAuthorizedAttemptWithoutEvidenceIsStillInFlight() {
    var admission = first.begin(costRequest(MODERATOR_MAX));
    var moderator = costAttempt(ModelFunction.MODERATOR, 1);
    first.authorize(admission.claim(), moderator, MODERATOR_MAX);
    first.finish(admission.claim());
    expire(moderator.operation().id());
    assertEquals("AUTHORIZED", attemptState(moderator.attempt().id()));
    assertReason(EconomicFailure.Reason.ATTEMPT_IN_FLIGHT,
        () -> first.resolveExposure(command(moderator.operation().id(), UUID.randomUUID(), "x")));
    assertEquals("EXPOSED", state(moderator.operation().id()));
  }

  @Test
  void knownUsageMustBeSettledAndIsNeverAssumedAsALoss() {
    var admission = first.begin(costRequest(MODERATOR_MAX));
    var moderator = costAttempt(ModelFunction.MODERATOR, 1);
    first.authorize(admission.claim(), moderator, MODERATOR_MAX);
    first.record(moderator.attempt().id(), evidence(PhysicalEvidence.Outcome.TIMEOUT,
        new TokenUsage(30, null, TokenUsage.Quality.REPORTED)));
    first.finish(admission.claim());
    expire(moderator.operation().id());
    assertReason(EconomicFailure.Reason.INVALID_EVIDENCE,
        () -> first.resolveExposure(command(moderator.operation().id(), UUID.randomUUID(), "x")));
    assertEquals(0, resolutions(moderator.operation().id()));
  }

  @Test
  void staleGenerationWrongCohortOtherOrganizationAndTerminalOperationsAreRejected() {
    var timedOut = moderatorTimeout();
    assertReason(EconomicFailure.Reason.STALE_CLAIM, () -> first.resolveExposure(new ExposureResolutionPort.Command(
        organization, course, timedOut.operation(), 2, decision(), actor())));
    assertReason(EconomicFailure.Reason.MISSING_CONFIGURATION, () -> first.resolveExposure(new ExposureResolutionPort.Command(
        organization, UUID.randomUUID(), timedOut.operation(), 1, decision(), actor())));
    // Un ADMIN de otra organización que conozca el operation_id no la ve.
    assertReason(EconomicFailure.Reason.MISSING_CONFIGURATION, () -> first.resolveExposure(new ExposureResolutionPort.Command(
        UUID.randomUUID(), course, timedOut.operation(), 1, decision(), actor())));
    assertReason(EconomicFailure.Reason.MISSING_CONFIGURATION,
        () -> first.resolveExposure(command(UUID.randomUUID(), UUID.randomUUID(), "x")));
    // Una operación ya liquidada con evidencia no es resoluble.
    var admission = first.begin(costRequest(TUTOR_MAX));
    var tutor = costAttempt(ModelFunction.TUTOR, 1);
    first.authorize(admission.claim(), tutor, TUTOR_MAX);
    first.record(tutor.attempt().id(), evidence(PhysicalEvidence.Outcome.VALID, new TokenUsage(10, 10, TokenUsage.Quality.REPORTED)));
    first.finish(admission.claim());
    assertEquals("CONFIRMED", state(tutor.operation().id()));
    assertReason(EconomicFailure.Reason.OPERATION_CLOSED,
        () -> first.resolveExposure(command(tutor.operation().id(), UUID.randomUUID(), "x")));
    assertEquals(0, resolutions(timedOut.operation()));
  }

  // ---------------------------------------------------------------- después de resolver

  @Test
  void lateEvidenceAfterTheResolutionIsKeptAsAFactButNeverDebitsTheStudent() {
    var timedOut = moderatorTimeout();
    first.resolveExposure(command(timedOut.operation(), UUID.randomUUID(), "Timeout"));
    first.record(timedOut.attempt(), evidence(PhysicalEvidence.Outcome.TIMEOUT,
        new TokenUsage(120, 40, TokenUsage.Quality.REPORTED)));
    assertEquals(120, jdbc.queryForObject("select input_tokens from llm.ai_call_log where id = ?", Integer.class, timedOut.attempt()));
    assertEquals(0, entries(timedOut.attempt()));
    assertEquals(0, settled().signum());
    assertEquals(0, reserved().signum());
    assertEquals("RELEASED", state(timedOut.operation()));
    UUID accountId = jdbc.queryForObject("select account_id from llm.gateway_economic_operations where id = ?",
        UUID.class, timedOut.operation());
    // Respaldo en base: un débito posterior a la resolución se rechaza aunque alguien saltee el código.
    assertThrows(DataAccessException.class, () -> jdbc.update("insert into llm.gateway_economic_entries"
        + "(account_id, attempt_id, evidence_reference, delta_usd, cost_quality) values (?, ?, 'forced', 0.1, 'CALCULATED')",
        accountId, timedOut.attempt()));
    trackingMatches();
  }

  @Test
  void lateEvidenceRacingTheResolutionNeverEndsAsDebitPlusRelease() throws Exception {
    for (int round = 0; round < RACE_ROUNDS; round++) {
      var timedOut = moderatorTimeout();
      var outcomes = race(
          () -> outcome(first, command(timedOut.operation(), UUID.randomUUID(), "Carrera " + timedOut.operation())),
          () -> {
            second.record(timedOut.attempt(), evidence(PhysicalEvidence.Outcome.TIMEOUT,
                new TokenUsage(120, 40, TokenUsage.Quality.REPORTED)));
            return "RECORDED";
          });
      int resolved = resolutions(timedOut.operation());
      int debits = entries(timedOut.attempt());
      BigDecimal held = jdbc.queryForObject("select held_usd from llm.gateway_economic_attempt_balances where attempt_id = ?",
          BigDecimal.class, timedOut.attempt());
      if (resolved == 1) {
        // Ganó la resolución: la evidencia queda como hecho, sin débito ni nueva retención.
        assertEquals("RESOLVED", outcomes.getFirst());
        assertEquals(0, debits);
        assertEquals(0, held.signum());
        assertEquals("RELEASED", state(timedOut.operation()));
      } else {
        // Ganó la evidencia: se liquida el costo real (la operación se confirma) y la resolución se rechaza.
        assertTrue(Set.of("OPERATION_CLOSED", "INVALID_EVIDENCE").contains(outcomes.getFirst()), outcomes.getFirst());
        assertEquals(1, debits);
        assertEquals("CONFIRMED", state(timedOut.operation()));
        assertTrue(entryTotal(timedOut.attempt()).compareTo(MODERATOR_MAX) <= 0, "el débito supera la reserva");
      }
      trackingMatches();
    }
  }

  // ---------------------------------------------------------------- contrato HTTP

  @Test
  void httpContractResolvesReplaysAndRejectsWithProblemDetails() throws Exception {
    var timedOut = moderatorTimeout();
    var mvc = mvc();
    releaseThreadOrganization();
    String path = "/api/llm/courses/" + course + "/ai-budget/exposures/" + timedOut.operation() + "/resolutions";
    String body = "{\"decision\":\"INSTITUTIONAL_LOSS\",\"expected_generation\":1,\"reason\":\"Timeout del clasificador\","
        + "\"evidence_reference\":\"G03-ECON-001\"}";
    String key = UUID.randomUUID().toString();
    asAdmin();
    try {
      // Sin organización afirmada por el Gateway no se puede probar la pertenencia: 404.
      mvc.perform(post(path).header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(body))
          .andExpect(status().isNotFound());
      // ADMIN de otra organización: 404, sin revelar la operación.
      mvc.perform(admin(post(path), UUID.randomUUID()).header("Idempotency-Key", UUID.randomUUID().toString())
              .contentType(MediaType.APPLICATION_JSON).content(body))
          .andExpect(status().isNotFound());
      mvc.perform(admin(post(path), organization).header("Idempotency-Key", key)
              .contentType(MediaType.APPLICATION_JSON).content(body))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.operation_id").value(timedOut.operation().toString()))
          .andExpect(jsonPath("$.decision").value("INSTITUTIONAL_LOSS"))
          .andExpect(jsonPath("$.released_usd").value("0.40000000"))
          .andExpect(jsonPath("$.released_credits").value("40000.000"))
          .andExpect(jsonPath("$.actor_user_id").value(ADMIN.toString()))
          .andExpect(jsonPath("$.replay").value(false));
      mvc.perform(admin(post(path), organization).header("Idempotency-Key", key)
              .contentType(MediaType.APPLICATION_JSON).content(body))
          .andExpect(status().isOk()).andExpect(jsonPath("$.replay").value(true));
      mvc.perform(admin(post(path), organization).header("Idempotency-Key", key)
              .contentType(MediaType.APPLICATION_JSON).content(body.replace("Timeout del clasificador", "Otro motivo")))
          .andExpect(status().isConflict()).andExpect(jsonPath("$.params.reason").value("IDEMPOTENCY_CONFLICT"));
      mvc.perform(admin(post(path), organization).header("Idempotency-Key", UUID.randomUUID().toString())
              .contentType(MediaType.APPLICATION_JSON).content(body))
          .andExpect(status().isConflict()).andExpect(jsonPath("$.params.reason").value("NOT_EXPOSED"))
          .andExpect(jsonPath("$.detail").value("La operación no está EXPOSED, ya fue resuelta o no retiene saldo"));
      mvc.perform(admin(post("/api/llm/courses/" + UUID.randomUUID() + "/ai-budget/exposures/" + timedOut.operation()
              + "/resolutions"), organization).header("Idempotency-Key", UUID.randomUUID().toString())
              .contentType(MediaType.APPLICATION_JSON).content(body))
          .andExpect(status().isNotFound());
      mvc.perform(admin(post(path), organization).header("Idempotency-Key", UUID.randomUUID().toString())
              .contentType(MediaType.APPLICATION_JSON).content(body.replace("INSTITUTIONAL_LOSS", "ZERO_COST")))
          .andExpect(status().isUnprocessableEntity());
      // La decisión queda auditada una sola vez, en la misma transacción; el replay no vuelve a auditar.
      assertEquals(1, jdbc.queryForObject("select count(*) from llm.audit_events where action = ? and resource_id = ?"
          + " and actor_user_id = ?", Integer.class, "economy.exposure.institutional-loss", timedOut.operation(), ADMIN));
    } finally {
      SecurityContextHolder.clearContext();
    }
    // Sin principal humano (p. ej. un servicio) la ruta no decide pérdidas institucionales.
    mvc.perform(admin(post(path), organization).header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isUnauthorized());
    assertEquals(1, resolutions(timedOut.operation()));
  }

  @Test
  void httpConflictsExplainWhyTheOperationIsNotResolvableYet() throws Exception {
    var admission = first.begin(costRequest(MODERATOR_MAX));
    var moderator = costAttempt(ModelFunction.MODERATOR, 1);
    first.authorize(admission.claim(), moderator, MODERATOR_MAX);
    first.record(moderator.attempt().id(), evidence(PhysicalEvidence.Outcome.TIMEOUT, TokenUsage.unknown()));
    String path = "/api/llm/courses/" + course + "/ai-budget/exposures/" + moderator.operation().id() + "/resolutions";
    String body = "{\"decision\":\"INSTITUTIONAL_LOSS\",\"expected_generation\":%d,\"reason\":\"r\",\"evidence_reference\":\"e\"}";
    var mvc = mvc();
    releaseThreadOrganization();
    asAdmin();
    try {
      mvc.perform(admin(post(path), organization).header("Idempotency-Key", UUID.randomUUID().toString())
              .contentType(MediaType.APPLICATION_JSON).content(body.formatted(1)))
          .andExpect(status().isConflict()).andExpect(jsonPath("$.params.reason").value("IN_FLIGHT"));
      first.finish(admission.claim());
      expire(moderator.operation().id());
      mvc.perform(admin(post(path), organization).header("Idempotency-Key", UUID.randomUUID().toString())
              .contentType(MediaType.APPLICATION_JSON).content(body.formatted(7)))
          .andExpect(status().isConflict()).andExpect(jsonPath("$.params.reason").value("STALE_GENERATION"));
    } finally {
      SecurityContextHolder.clearContext();
    }
    assertEquals("EXPOSED", state(moderator.operation().id()));
  }

  // ---------------------------------------------------------------- lectura administrativa

  @Test
  void listingGivesWhatTheResolutionNeedsAndExplainsWhyItIsNotResolvableYet() {
    var admission = first.begin(costRequest(MODERATOR_MAX));
    var moderator = costAttempt(ModelFunction.MODERATOR, 1);
    first.authorize(admission.claim(), moderator, MODERATOR_MAX);
    first.record(moderator.attempt().id(), evidence(PhysicalEvidence.Outcome.TIMEOUT, TokenUsage.unknown()));
    UUID operation = moderator.operation().id();
    // Lease vigente y luego request abierta: los mismos IN_FLIGHT que rechazaría la resolución.
    assertEquals(ExposureResolutionPort.Blocker.IN_FLIGHT, onlyExposure().blocker());
    expire(operation);
    assertEquals(ExposureResolutionPort.Blocker.IN_FLIGHT, onlyExposure().blocker());
    first.finish(admission.claim());
    var ready = onlyExposure();
    assertTrue(ready.resolvable());
    assertEquals(operation, ready.operationId());
    assertEquals(1, ready.generation());
    assertEquals(student, ready.origin().studentId());
    assertEquals(jdbc.queryForObject("select function_key from llm.gateway_economic_operations where id = ?",
        String.class, operation), ready.origin().functionKey());
    assertEquals("request", ready.origin().requestId());
    assertEquals(0, ready.retention().heldUsd().compareTo(MODERATOR_MAX));
    assertEquals(1, ready.retention().attempts());
    // La generación listada es la que acepta la resolución; resuelta, deja de figurar.
    var resolution = first.resolveExposure(new ExposureResolutionPort.Command(organization, course, ready.operationId(),
        ready.generation(), new ExposureResolutionPort.Decision("Timeout", "TICKET-G03-2", UUID.randomUUID()), actor()));
    assertEquals(0, resolution.releasedUsd().compareTo(ready.retention().heldUsd()));
    assertEquals(0, exposures(organization, course, 10).total());
  }

  @Test
  void listingMarksAuthorizedAttemptsInFlightAndReportedUsageAsUsageKnown() {
    var admission = first.begin(costRequest(MODERATOR_MAX));
    var authorized = costAttempt(ModelFunction.MODERATOR, 1);
    first.authorize(admission.claim(), authorized, MODERATOR_MAX);
    first.finish(admission.claim());
    expire(authorized.operation().id());
    assertEquals("AUTHORIZED", attemptState(authorized.attempt().id()));
    assertEquals(ExposureResolutionPort.Blocker.IN_FLIGHT, exposure(authorized.operation().id()).blocker());
    // Un conteo reportado con retención vigente: corresponde liquidar, no asumir la pérdida.
    var counted = moderatorTimeout();
    jdbc.update("update llm.ai_call_log set input_tokens = 10, usage_quality = 'REPORTED' where id = ?", counted.attempt());
    assertEquals(ExposureResolutionPort.Blocker.USAGE_KNOWN, exposure(counted.operation()).blocker());
    assertReason(EconomicFailure.Reason.INVALID_EVIDENCE,
        () -> first.resolveExposure(command(counted.operation(), UUID.randomUUID(), "x")));
  }

  @Test
  void listingIsIsolatedByOrganizationAndCohortAndPagesOldestFirst() {
    var older = moderatorTimeout();
    var newer = moderatorTimeout();
    var page = exposures(organization, course, 1);
    assertEquals(2, page.total());
    assertEquals(1, page.items().size());
    assertEquals(older.operation(), page.items().getFirst().operationId());
    assertEquals(newer.operation(), exposures(organization, course, 10).items().getLast().operationId());
    // Otra organización u otra cohorte no ven nada ni aprenden que existe.
    assertEquals(0, exposures(UUID.randomUUID(), course, 10).total());
    assertTrue(exposures(UUID.randomUUID(), course, 10).items().isEmpty());
    assertEquals(0, exposures(organization, UUID.randomUUID(), 10).total());
    // Una operación ya resuelta deja de figurar; las demás siguen.
    first.resolveExposure(command(older.operation(), UUID.randomUUID(), "Timeout"));
    assertEquals(1, exposures(organization, course, 10).total());
  }

  @Test
  void httpListingRequiresAHumanAdministratorOfTheOwningOrganization() throws Exception {
    var timedOut = moderatorTimeout();
    var mvc = mvc();
    releaseThreadOrganization();
    String path = "/api/llm/courses/" + course + "/ai-budget/exposures";
    asAdmin();
    try {
      mvc.perform(admin(get(path), organization))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.course_cohort_id").value(course.toString()))
          .andExpect(jsonPath("$.unit").value("CREDITS"))
          .andExpect(jsonPath("$.total").value(1))
          .andExpect(jsonPath("$.items[0].operation_id").value(timedOut.operation().toString()))
          .andExpect(jsonPath("$.items[0].expected_generation").value(1))
          .andExpect(jsonPath("$.items[0].student_id").value(student.toString()))
          .andExpect(jsonPath("$.items[0].held_usd").value("0.40000000"))
          .andExpect(jsonPath("$.items[0].held_credits").value("40000.000"))
          .andExpect(jsonPath("$.items[0].attempts").value(1))
          .andExpect(jsonPath("$.items[0].request_id").value("request"))
          .andExpect(jsonPath("$.items[0].resolvable").value(true))
          .andExpect(jsonPath("$.items[0].blocked_by").doesNotExist());
      // ADMIN de otra organización: lista vacía, sin revelar la operación.
      mvc.perform(admin(get(path), UUID.randomUUID())).andExpect(status().isOk())
          .andExpect(jsonPath("$.total").value(0)).andExpect(jsonPath("$.items").isEmpty());
      // Sin organización afirmada por el Gateway: 404, igual que la resolución.
      mvc.perform(get(path)).andExpect(status().isNotFound());
      mvc.perform(admin(get(path), organization).param("limit", "0")).andExpect(status().isUnprocessableEntity());
      mvc.perform(admin(get(path), organization).param("limit", "201")).andExpect(status().isUnprocessableEntity());
      mvc.perform(admin(get("/api/llm/courses/not-a-uuid/ai-budget/exposures"), organization))
          .andExpect(status().isUnprocessableEntity());
    } finally {
      SecurityContextHolder.clearContext();
    }
    // Sin principal humano no se lista.
    mvc.perform(admin(get(path), organization)).andExpect(status().isUnauthorized());
  }

  private ExposureResolutionPort.Exposure onlyExposure() {
    var page = exposures(organization, course, 10);
    assertEquals(1, page.total());
    return page.items().getFirst();
  }

  private ExposureResolutionPort.Exposure exposure(UUID operation) {
    return exposures(organization, course, 10).items().stream().filter(item -> item.operationId().equals(operation))
        .findFirst().orElseThrow();
  }

  private ExposureResolutionPort.Exposures exposures(UUID organizationId, UUID cohort, int limit) {
    return first.pendingExposures(new ExposureResolutionPort.Query(organizationId, cohort, limit));
  }

  private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder admin(
      org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, UUID organizationId) {
    return request.header("X-Principal-Type", "user").header("X-Organization-Id", organizationId.toString());
  }

  // En HTTP la organización sale del header del Gateway, como en producción, no del hilo del fixture.
  private void releaseThreadOrganization() {
    if (organizationBinding != null) {
      organizationBinding.close();
      organizationBinding = null;
    }
  }

  private MockMvc mvc() {
    var audit = new AuditRepository(jdbc);
    var ledger = adapter(jdbc);
    var individual = new IndividualBudgetService(ledger, mock(CourseMembershipPort.class),
        new IndividualBudgetSettings(null, null, null, null, null), audit);
    var controller = new IndividualBudgetController(individual, mock(GoldenSetAuthorization.class),
        mock(CourseAuthorization.class), mock(TutorGatewayAuthorization.class), mock(OrganizationAdministration.class),
        new ExposureResolutionService(ledger, new OrganizationScopeContext()));
    return MockMvcBuilders.standaloneSetup(controller)
        .setControllerAdvice(new ApiExceptionHandler(), new AiConsumptionExceptionHandler()).build();
  }

  private static void asAdmin() {
    var auth = UsernamePasswordAuthenticationToken.authenticated(
        ADMIN.toString(), null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    auth.setDetails(new GatewayCallerDetails(ADMIN.toString(), "admin-request", "00-trace", Set.of("ADMIN")));
    SecurityContextHolder.getContext().setAuthentication(auth);
  }

  // ---------------------------------------------------------------- helpers

  private record TimedOut(UUID operation, UUID attempt) { }

  private TimedOut moderatorTimeout() {
    var admission = first.begin(costRequest(MODERATOR_MAX));
    var moderator = costAttempt(ModelFunction.MODERATOR, 1);
    assertTrue(first.authorize(admission.claim(), moderator, MODERATOR_MAX));
    first.record(moderator.attempt().id(), evidence(PhysicalEvidence.Outcome.TIMEOUT, TokenUsage.unknown()));
    first.finish(admission.claim());
    expire(moderator.operation().id());
    return new TimedOut(moderator.operation().id(), moderator.attempt().id());
  }

  private ExposureResolutionPort.Command command(UUID operation, UUID key, String reason) {
    return new ExposureResolutionPort.Command(organization, course, operation, 1,
        new ExposureResolutionPort.Decision(reason, "TICKET-G03-1", key),
        new ExposureResolutionPort.Actor(ADMIN, "admin-request", "00-22222222222222222222222222222222-2222222222222222-01"));
  }

  private static ExposureResolutionPort.Decision decision() {
    return new ExposureResolutionPort.Decision("x", "ticket", UUID.randomUUID());
  }

  private static ExposureResolutionPort.Actor actor() {
    return new ExposureResolutionPort.Actor(ADMIN, "req", "trace");
  }

  private static String outcome(JdbcEconomicLedgerAdapter adapter, ExposureResolutionPort.Command command) {
    try {
      adapter.resolveExposure(command);
      return "RESOLVED";
    } catch (EconomicFailure failure) {
      return failure.reason().name();
    }
  }

  private static void assertReason(EconomicFailure.Reason reason, org.junit.jupiter.api.function.Executable action) {
    assertEquals(reason, assertThrows(EconomicFailure.class, action).reason());
  }

  private ProviderCostLedgerPort.Request costRequest(BigDecimal maximum) {
    return new ProviderCostLedgerPort.Request(account,
        new LogicalOperation.Key("synthetic-service", "cost-request", UUID.randomUUID(), "a".repeat(64)),
        new AiCallAttribution(AiCallDomain.TUTOR, course, student),
        new ProviderCostLedgerPort.RequestTerms(maximum, BigDecimal.ZERO, Instant.now().plusSeconds(60)),
        new LogicalOperation.Trace("request", "synthetic-trace"));
  }

  private PhysicalAttemptPort.Request costAttempt(ModelFunction function, int ordinal) {
    var physical = new PhysicalAttemptPort.Operation(UUID.randomUUID(), function,
        new AiCallAttribution(AiCallDomain.TUTOR, course, student), new LogicalOperation.Trace("request", "synthetic-trace"));
    var attempt = new Attempt(UUID.randomUUID(), ordinal, new Target("synthetic", "synthetic-model", UUID.randomUUID()),
        new PriceSnapshot(BigDecimal.ONE, new BigDecimal("2"), "synthetic-v1", Instant.EPOCH));
    return new PhysicalAttemptPort.Request(physical, attempt, Instant.now().plusSeconds(30).truncatedTo(ChronoUnit.MICROS));
  }

  private static PhysicalEvidence evidence(PhysicalEvidence.Outcome outcome, TokenUsage usage) {
    return new PhysicalEvidence(outcome, usage, 1520);
  }

  private JdbcEconomicLedgerAdapter adapter(JdbcTemplate template) {
    return new JdbcEconomicLedgerAdapter(template, new DataSourceTransactionManager(template.getDataSource()),
        new AuditRepository(template), null, new ObjectMapper());
  }

  // Margen amplio: el reloj de Postgres puede retroceder ~2 s (VM de Docker en WSL2).
  private void expire(UUID id) {
    jdbc.update("update llm.gateway_economic_operations set lease_expires_at = clock_timestamp() - interval '1 minute'"
        + " where id = ?", id);
  }

  private BigDecimal reserved() {
    return first.balance(account).reservedUsd();
  }

  private BigDecimal settled() {
    return first.balance(account).settledUsd();
  }

  private BigDecimal lotReserved() {
    return jdbc.queryForObject("select reserved_usd from llm.credit_lot_positions where course_cohort_id = ? and student_id = ?",
        BigDecimal.class, course, student);
  }

  private BigDecimal lotConsumed() {
    return jdbc.queryForObject("select consumed_usd from llm.credit_lot_positions where course_cohort_id = ? and student_id = ?",
        BigDecimal.class, course, student);
  }

  private void trackingMatches() {
    assertTrue(jdbc.queryForObject("select llm.credit_positions_match(?)", Boolean.class, course));
  }

  private String state(UUID operation) {
    return jdbc.queryForObject("select state from llm.gateway_economic_operations where id = ?", String.class, operation);
  }

  private String attemptState(UUID attempt) {
    return jdbc.queryForObject("select attempt_state from llm.ai_call_log where id = ?", String.class, attempt);
  }

  private int entries(UUID attempt) {
    return jdbc.queryForObject("select count(*) from llm.gateway_economic_entries where attempt_id = ?", Integer.class, attempt);
  }

  private BigDecimal entryTotal(UUID attempt) {
    return jdbc.queryForObject("select coalesce(sum(delta_usd), 0) from llm.gateway_economic_entries where attempt_id = ?",
        BigDecimal.class, attempt);
  }

  private int resolutions(UUID operation) {
    return jdbc.queryForObject("select count(*) from llm.gateway_economic_exposure_resolutions where operation_id = ?",
        Integer.class, operation);
  }

  private int events(UUID operation, String type) {
    return jdbc.queryForObject("select count(*) from llm.gateway_economic_events where operation_id = ? and event_type = ?",
        Integer.class, operation, type);
  }

  private static <T> List<T> race(Callable<T> firstAction, Callable<T> secondAction) throws Exception {
    var ready = new CountDownLatch(2);
    var go = new CountDownLatch(1);
    try (var executor = Executors.newFixedThreadPool(2)) {
      Callable<T> one = () -> {
        ready.countDown();
        assertTrue(go.await(10, TimeUnit.SECONDS));
        return firstAction.call();
      };
      Callable<T> two = () -> {
        ready.countDown();
        assertTrue(go.await(10, TimeUnit.SECONDS));
        return secondAction.call();
      };
      var a = executor.submit(one);
      var b = executor.submit(two);
      assertTrue(ready.await(10, TimeUnit.SECONDS));
      go.countDown();
      return List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
    }
  }
}
