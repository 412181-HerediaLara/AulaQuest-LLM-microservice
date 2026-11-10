package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseBudgetRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.AssignAllocation;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.NewAllocation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AllocationBookkeeping;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseBudgetService;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** PostgreSQL real: un replay nunca cambia de cohorte ni reaplica una operación histórica. */
class AllocationReplayIsolationIT {
  private static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>(
      DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
  private final UUID course = UUID.randomUUID();
  private final UUID otherCourse = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID key = UUID.randomUUID();
  private final UUID author = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("backoffice-service", author, "allocation-replay", null);
  private JdbcTemplate jdbc;
  private CourseBudgetRepository budgets;
  private CourseBudgetService service;
  private AllocationBookkeeping bookkeeping;
  private CourseMembershipPort memberships;

  @BeforeAll
  static void migrate() {
    DATABASE.start();
    Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true).load().migrate();
  }

  @AfterAll
  static void stop() {
    DATABASE.stop();
  }

  @BeforeEach
  void configure() {
    var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
    jdbc = new JdbcTemplate(source);
    budgets = new CourseBudgetRepository(jdbc);
    memberships = mock(CourseMembershipPort.class);
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("STUDENT", "ACTIVE"));
    var mapper = new ObjectMapper();
    bookkeeping = new AllocationBookkeeping(new IdempotencyRepository(jdbc, mapper), mock(AuditLoggingPort.class),
        mapper, new TransactionTemplate(new DataSourceTransactionManager(source)));
    service = new CourseBudgetService(budgets, mock(AiConsumptionQueryPort.class), memberships, bookkeeping);
    for (UUID owned : java.util.List.of(course, otherCourse)) {
      jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,'a0000000-0000-4000-8000-000000000001') on conflict do nothing", owned);
    }
    budgets.appendBudget(course, 1, BigDecimal.TEN, "synthetic", actor);
    budgets.appendBudget(otherCourse, 1, BigDecimal.TEN, "synthetic", actor);
  }

  @Test
  void aKeyCannotReplayAnotherCohortEvenWithTheSameActorStudentAndAmount() {
    var first = service.assign(command(course));
    assertThat(service.assign(command(course))).isEqualTo(first);
    assertThatThrownBy(() -> service.assign(command(otherCourse))).isInstanceOf(IdempotencyConflictException.class);
    assertThat(budgets.latestAllocations(otherCourse)).isEmpty();
    assertThat(rows()).isEqualTo(1);
  }

  @Test
  void administrativeWritesProtectExistingCommitmentsWithNewChargingDisabled() {
    service.assign(command(course));
    var ledger = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.JdbcEconomicLedgerAdapter(jdbc,
        new DataSourceTransactionManager(jdbc.getDataSource()));
    var account = new ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount(
        ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount.Kind.STUDENT, course, student);
    ledger.open(new ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.AccountOpening(
        account, java.time.Instant.EPOCH, BigDecimal.ZERO, "synthetic-opening"));
    var operation = new ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation(
        new ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation.Key("synthetic-service", "test", UUID.randomUUID(), "a".repeat(64)),
        account, new ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation.Terms(
            ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.TUTOR, "synthetic", new BigDecimal("0.80")),
        new ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation.Trace("synthetic", "trace"),
        new ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution(
            ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain.TUTOR, course, student));
    var held = ledger.reserve(operation, java.time.Duration.ofMinutes(1));
    var guard = new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.LogicalBalanceGuard(
        new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.JdbcLogicalBalanceFloorAdapter(jdbc),
        new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayEconomicSettings(false, false, "", true));
    var protectedService = new CourseBudgetService(budgets, mock(AiConsumptionQueryPort.class), memberships, bookkeeping, guard);
    assertThatThrownBy(() -> protectedService.assign(
        new AssignAllocation(course, List.of(student), "0.79", "synthetic", UUID.randomUUID(), actor)))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.consumption.AmountBelowMinimumException.class);
    ledger.release(held.claim());
    protectedService.assign(new AssignAllocation(course, List.of(student), "0.79", "synthetic", UUID.randomUUID(), actor));
    assertThat(budgets.latestAllocations(course).get(student)).isEqualByComparingTo("0.79");
  }

  @Test
  void aHistoricalFingerprintReplaysOnlyWithUnambiguousPersistedCourseEvidence() throws Exception {
    var first = service.assign(command(course));
    makeHistorical();
    assertThat(service.assign(command(course))).isEqualTo(first);
    assertThatThrownBy(() -> service.assign(command(otherCourse))).isInstanceOf(IdempotencyConflictException.class);
    assertThat(rows()).isEqualTo(1);
  }

  @Test
  void anAmbiguousHistoricalKeyIsNotReplayedOrReapplied() throws Exception {
    service.assign(command(course));
    makeHistorical();
    budgets.appendAllocations("PROFESSOR_ASSIGNMENT", List.of(
        new NewAllocation(otherCourse, student, BigDecimal.ONE, "synthetic", key, actor)));
    assertThatThrownBy(() -> service.assign(command(course))).isInstanceOf(IdempotencyConflictException.class);
    assertThat(rows()).isEqualTo(2);
  }

  @Test
  void concurrentCohortsCompetingForTheSameKeyApplyOnlyOneCommand() throws Exception {
    var start = new CountDownLatch(1);
    try (var workers = Executors.newFixedThreadPool(2)) {
      var first = workers.submit(() -> competing(course, start));
      var second = workers.submit(() -> competing(otherCourse, start));
      start.countDown();
      assertThat(first.get() + second.get()).isEqualTo(1);
    }
    assertThat(rows()).isEqualTo(1);
  }

  @Test
  void equalTimestampsUseTheSameDeterministicOrderInAllAllocationViews() {
    var when = java.time.Instant.now();
    for (String suffix : List.of("000000000001", "000000000002")) {
      jdbc.update("insert into llm.student_ai_allocation"
          + " (id,course_cohort_id,student_id,allocated_usd,source,idempotency_key,created_by,created_at)"
          + " values (?,?,?,?,'PROFESSOR_ASSIGNMENT',?,?,?)",
          UUID.fromString("00000000-0000-4000-8000-" + suffix), course, student,
          new BigDecimal(suffix.endsWith("1") ? "1" : "2"), UUID.randomUUID(), author, java.sql.Timestamp.from(when));
    }
    assertThat(budgets.latestAllocations(course).get(student)).isEqualByComparingTo("2");
    assertThat(budgets.poolsOf(List.of(course)).get(course).allocatedUsd()).isEqualByComparingTo("2");
  }

  private int competing(UUID target, CountDownLatch start) throws InterruptedException {
    start.await();
    try {
      service.assign(command(target));
      return 1;
    } catch (IdempotencyConflictException conflict) {
      return 0;
    }
  }

  private AssignAllocation command(UUID target) {
    return new AssignAllocation(target, List.of(student), "1", "synthetic", key, actor);
  }

  private int rows() {
    return jdbc.queryForObject("select count(*) from llm.student_ai_allocation where idempotency_key = ?", Integer.class, key);
  }

  private void makeHistorical() throws Exception {
    String text = student + ",|1.0000|synthetic";
    String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    jdbc.update("update llm.idempotency_requests set request_hash = ? where idempotency_key = ?", hash, key);
  }
}
