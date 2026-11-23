package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.http.OrganizationServiceToken;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.market.AccountingHoldVerifier;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.market.VerifiedMarketPurchaseEvidence;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.JdbcEconomicLedgerAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.CreditLedgerJournal;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcFundingApprovals;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcCreditEconomyQueries;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcManagedCredits;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ManagedCreditPort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcFundingBacking;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcFundingRequests;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcMarketCapacity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcMarketChannel;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.NewAllocation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingApprovalPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingBackingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MonetaryDebitVerificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MonetaryDebitVerificationPort.Status;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands.Caller;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands.Reservation;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands.Settlement;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException.Code;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketCreditChannelService;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketPoolProvisioningService;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseBudgetRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialRevision;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.TokenUsage;
import java.time.Duration;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** B8 channel over the real B7 core and PostgreSQL. Accounting is a test fake:
 * these tests prove LLM-side guarantees, never a real payment or an E2E flow. */
class CreditMarketChannelIT {
  private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
      DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
  private static final String TRACE = "00-11111111111111111111111111111111-1111111111111111-01";
  private static final String OFFER = "1234";
  private static final long PACKAGE = 5000;
  private static CreditMarketChannelIT legacyUpgrade;
  private static UUID legacyPool;
  private static String legacyOrder;
  private JdbcTemplate jdbc;
  private UUID course;
  private UUID organization;
  private UUID student;
  private UUID actor;
  private FakeAccounting accounting;

  @BeforeAll
  static void migrate() {
    POSTGRES.start();
    Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
        .schemas("llm").defaultSchema("llm").target("209").load().migrate();
    legacyUpgrade = new CreditMarketChannelIT();
    legacyUpgrade.seed();
    legacyPool = legacyUpgrade.provisionLegacy("0.10");
    legacyOrder = UUID.randomUUID().toString();
    legacyUpgrade.seedHistoricalReservation();
    var upgrade = Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
        .schemas("llm").defaultSchema("llm").load();
    // V210, V211, V212 (chat del agente), V213 (REQUEST_TOO_LARGE), V214 (origen SECTION), V215 (nombre de golden set), V217 (marca del prompt docente)
    // V218 (modelos y fondos por organización), V219 (avisos de evaluador), V220 (manuales de ayuda),
    // V221 a V223 (institucional, evaluador y políticas por organización, organización obligatoria),
    // V225 (asistente por niveles), V236 (acción del filtro) y V234 (resolución de retenciones EXPOSED) y V235 (función CODE_AGENT), V248 y V249 (key propia del alumno) y V250 a V255 (modo por función, razón de ruteo, modelos BYOK, endurecimiento de keys, turnos del asistente), V256 (rutas de pantalla del centro de ayuda) y V258 (imágenes y detalle de pasos de los manuales), que no tocan el Mercado de Créditos. y V259 a V265 (modos por función: política de disponibilidad, retenciones y razón de ruteo ORG_FALLBACK), V266 (excepciones de política por curso) y V267 (espera al proveedor de la inferencia) y V270 (BYOK con cualquier proveedor), y V271 a V274 (cuaderno del alumno: fuentes propias, conversaciones, notas e intentos de reindexado), V276 (política y modelo propios del agente del curso), V277 (precios de los modelos de producción) y V278 (key del docente para el agente de código), y V279 a V282 (cuaderno del alumno: perfil del profesor, resúmenes, selección de fuentes por conversación y turnos), V286 (índice léxico por idioma), V288 a V290 (corrector de prácticos), V291 y V292 (catálogo BYOK de Codex, disponibilidad de secciones del RAG), V293 (lo que fija el docente del cuaderno por curso), V294 (interacciones del cuaderno por período) y V295 (interruptores de las keys de alumnos).
    // V300: conversaciones del cuaderno. V301: atribución cosmética del cuaderno. V302: catálogo BYOK.
    // V303 y V304: configuración institucional y por curso del cuaderno.
    // V305 y V306: tope de links y notas y reinicio mensual del cuaderno. V307 a V327: evaluador sostenible (skills por defecto, retiro de overlays y grupos de estabilidad, procedencia de notas, sistema único de skills, correcciones de notas, ensayo del modelo, copiloto de calibración, corrida de desafío por borrador, retiro de overlays de desafío, dudas y equipo del evaluador, reglas del docente, deriva y líneas base de calibración, retiro de tablas muertas, guía base del evaluador).
    // V328–V329 (key y tope diario del cuaderno), V330 (tool calling verificado) y V331 (plan del resumen y
    // PDF del cuaderno, SDD 22) y V332 (respaldo programado de la política por función).
    // V333 adds the notebook model preference and V334 moves BYOK to its catalog, without changing
    // credit-market data.
    assertThat(upgrade.migrate().migrationsExecuted).isEqualTo(93);
    assertThat(upgrade.migrate().migrationsExecuted).isZero();
  }

  @AfterAll
  static void stop() {
    POSTGRES.stop();
  }

  @BeforeEach
  void seed() {
    jdbc = database();
    course = UUID.randomUUID();
    organization = UUID.randomUUID();
    student = UUID.randomUUID();
    actor = UUID.randomUUID();
    accounting = new FakeAccounting();
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?)", course, organization);
    jdbc.update("insert into llm.course_ai_budget(course_cohort_id,version,total_usd,created_by) values (?,1,1,?)", course, actor);
    jdbc.update("insert into llm.student_ai_allocation(course_cohort_id,student_id,allocated_usd,source,idempotency_key,created_by)"
        + " values (?,?,0.10,'PROFESSOR_ASSIGNMENT',?,?)", course, student, UUID.randomUUID(), actor);
    jdbc.queryForObject("select llm.credit_import_cohort(?,?,?,'checkpoint-test',?)", Object.class, course, organization,
        "approved-test-cut", TRACE);
    // Seed an already activated cohort for tests of order commands.
    jdbc.update("update llm.credit_economy_cohorts set mode='MANAGED',transition_reference='approved-test-frontend'"
        + " where course_cohort_id=?", course);
  }

  // ---------------------------------------------------------------- default fail-closed

  @Test
  void b7CoreWithoutTheEnabledChannelStillRejectsEveryCommercialOrder() {
    UUID pool = provision("0.10");
    var core = new JdbcMarketCapacity(jdbc, manager(jdbc), new ObjectMapper(), Optional.empty());
    var order = new MarketCapacityPort.Order(new CreditProvenancePort.Scope(organization, course),
        new CallerIdentity("tpi-market", null, "r", TRACE), UUID.randomUUID(), pool, UUID.randomUUID().toString(), student,
        "DIRECT_PURCHASE", new BigDecimal("0.05"), "b8:reservation");
    assertThatThrownBy(() -> core.reserve(order)).isInstanceOf(IllegalStateException.class);
    assertThat(count("credit_market_orders")).isZero();
  }

  @Test
  void enabledChannelWithoutAgreedVerifierReservesButNeverDeliversOrCancels() {
    UUID pool = provision("0.10");
    var service = service(jdbc, null);
    String order = UUID.randomUUID().toString();
    var view = service.reserve(caller(), reservation(order, pool, student, PACKAGE));
    assertThat(view.state()).isEqualTo("RESERVED");
    expect(Code.PAYMENT_UNVERIFIABLE, () -> service.credit(caller(), settlement(order, "hold-1")));
    expect(Code.PAYMENT_UNVERIFIABLE, () -> service.cancel(caller(), settlement(order, "hold-1")));
    assertThat(service.order(caller(), course, order).state()).isEqualTo("RESERVED");
    assertThat(allocations()).isZero();
  }

  // ---------------------------------------------------------------- pool link and query

  @Test
  void linkOnlyFindsAPoolProvisionedByAnAuthorizedHumanAndNeverCreatesOne() {
    var service = service(jdbc, accounting);
    expect(Code.CAPACITY_POOL_NOT_FOUND, () -> service.link(caller(), new MarketChannelCommands.PoolLink(course, OFFER, PACKAGE)));
    assertThat(count("credit_market_caps")).isZero();
    UUID pool = provision("0.10");
    var linked = service.link(caller(), new MarketChannelCommands.PoolLink(course, OFFER, PACKAGE));
    assertThat(linked.pool()).isEqualTo(pool);
    assertThat(linked.state()).isEqualTo("OPEN");
    assertThat(linked.packagesAvailable()).isEqualTo(2);
    assertThat(MarketChannelCommands.credits(linked.amounts().availableUsd())).isEqualTo(10_000);
    expect(Code.INVALID_REQUEST, () -> service.link(caller(), new MarketChannelCommands.PoolLink(course, OFFER, 5)));
    expect(Code.CONTEXT_NOT_FOUND, () -> service.link(foreign(), new MarketChannelCommands.PoolLink(course, OFFER, PACKAGE)));
    expect(Code.CONTEXT_NOT_FOUND, () -> service.pool(caller(), UUID.randomUUID(), pool));
    expect(Code.CAPACITY_POOL_NOT_FOUND, () -> service.pool(caller(), course, UUID.randomUUID()));
  }

  // ---------------------------------------------------------------- reservation

  @Test
  void reservationReplaysAndRejectsChangedTermsWithoutSideEffects() {
    UUID pool = provision("0.10");
    var service = service(jdbc, accounting);
    String order = UUID.randomUUID().toString();
    var first = service.reserve(caller(), reservation(order, pool, student, PACKAGE));
    var replay = service.reserve(caller(), reservation(order, pool, student, PACKAGE));
    assertThat(replay.reservation()).isEqualTo(first.reservation());
    expect(Code.IDEMPOTENCY_CONFLICT, () -> service.reserve(caller(), reservation(order, pool, student, 2 * PACKAGE)));
    expect(Code.IDEMPOTENCY_CONFLICT, () -> service.reserve(caller(), reservation(order, pool, UUID.randomUUID(), PACKAGE)));
    expect(Code.IDEMPOTENCY_CONFLICT, () -> service.reserve(caller(),
        new Reservation(course, order, OFFER, UUID.randomUUID(), student, PACKAGE)));
    expect(Code.CAPACITY_POOL_NOT_FOUND, () -> service.reserve(caller(),
        new Reservation(course, UUID.randomUUID().toString(), "5678", pool, student, PACKAGE)));
    assertThat(count("credit_market_orders")).isEqualTo(1);
    assertThat(poolReserved(pool)).isEqualByComparingTo("0.05");
  }

  @Test
  void insufficientCapacityIsADurableRejectionThatReplaysAndIsNeverCharged() {
    UUID pool = provision("0.05");
    var service = service(jdbc, accounting);
    service.reserve(caller(), reservation(UUID.randomUUID().toString(), pool, student, PACKAGE));
    String late = UUID.randomUUID().toString();
    var rejected = service.reserve(caller(), reservation(late, pool, student, PACKAGE));
    assertThat(rejected.state()).isEqualTo("REJECTED");
    assertThat(service.reserve(caller(), reservation(late, pool, student, PACKAGE)).state()).isEqualTo("REJECTED");
    accounting.commit("hold-late", late, student);
    expect(Code.ORDER_STATE_CONFLICT, () -> service.credit(caller(), settlement(late, "hold-late")));
    assertThat(allocations()).isZero();
  }

  @Test
  void lastPackageRaceOverIndependentConnectionsReservesExactlyOnce() throws Exception {
    UUID pool = provision("0.05");
    var first = service(jdbc, accounting);
    var second = service(database(), accounting);
    String a = UUID.randomUUID().toString();
    String b = UUID.randomUUID().toString();
    var outcomes = race(() -> first.reserve(caller(), reservation(a, pool, student, PACKAGE)).state(),
        () -> second.reserve(caller(), reservation(b, pool, UUID.randomUUID(), PACKAGE)).state());
    assertThat(outcomes).containsExactlyInAnyOrder("RESERVED", "REJECTED");
    assertThat(poolReserved(pool)).isEqualByComparingTo("0.05");
    reconciles();
  }

  @Test
  void lostReservationResponseIsRecoveredByOrderWithoutASecondReservation() {
    UUID pool = provision("0.10");
    var service = service(jdbc, accounting);
    String order = UUID.randomUUID().toString();
    UUID reservation = service.reserve(caller(), reservation(order, pool, student, PACKAGE)).reservation();
    var restarted = service(database(), accounting);
    var recovered = restarted.order(caller(), course, order);
    assertThat(recovered.reservation()).isEqualTo(reservation);
    assertThat(recovered.state()).isEqualTo("RESERVED");
    assertThat(restarted.reserve(caller(), reservation(order, pool, student, PACKAGE)).reservation()).isEqualTo(reservation);
    assertThat(count("credit_market_orders")).isEqualTo(1);
    expect(Code.ORDER_NOT_FOUND, () -> restarted.order(caller(), course, UUID.randomUUID().toString()));
  }

  @Test
  void ordersAreIsolatedByCallerCohortAndOrganization() {
    UUID pool = provision("0.10");
    var service = service(jdbc, accounting);
    String order = UUID.randomUUID().toString();
    service.reserve(caller(), reservation(order, pool, student, PACKAGE));
    var otherService = new Caller("another-service", organization, "r", TRACE);
    expect(Code.ORDER_NOT_FOUND, () -> service.order(otherService, course, order));
    expect(Code.CONTEXT_NOT_FOUND, () -> service.order(foreign(), course, order));
    expect(Code.CONTEXT_NOT_FOUND, () -> service.order(caller(), UUID.randomUUID(), order));
    expect(Code.CAPACITY_POOL_NOT_FOUND, () -> service.pool(caller(), course, UUID.randomUUID()));
  }

  // ---------------------------------------------------------------- delivery

  @Test
  void deliveryRequiresAVerifiedCommittedDebitBoundToTheSameOrderOfferAndQuantity() {
    UUID pool = provision("0.10");
    var service = service(jdbc, accounting);
    String order = UUID.randomUUID().toString();
    service.reserve(caller(), reservation(order, pool, student, PACKAGE));
    expect(Code.PAYMENT_UNVERIFIABLE, () -> service.credit(caller(), settlement(order, "unknown-hold")));
    accounting.hold("hold-1", order, student);
    expect(Code.PAYMENT_HELD, () -> service.credit(caller(), settlement(order, "hold-1")));
    accounting.commit("hold-other-buyer", order, UUID.randomUUID());
    expect(Code.PAYMENT_EVIDENCE_MISMATCH, () -> service.credit(caller(), settlement(order, "hold-other-buyer")));
    accounting.commit("hold-other-order", UUID.randomUUID().toString(), student);
    expect(Code.PAYMENT_EVIDENCE_MISMATCH, () -> service.credit(caller(), settlement(order, "hold-other-order")));
    // A debit for a smaller package or another offer never delivers this order.
    accounting.commitFor("hold-smaller", order, student, OFFER, PACKAGE / 2);
    expect(Code.PAYMENT_EVIDENCE_MISMATCH, () -> service.credit(caller(), settlement(order, "hold-smaller")));
    accounting.commitFor("hold-other-offer", order, student, "mercado-offer-ia-1000", PACKAGE);
    expect(Code.PAYMENT_EVIDENCE_MISMATCH, () -> service.credit(caller(), settlement(order, "hold-other-offer")));
    accounting.release("hold-released", order, student);
    expect(Code.PAYMENT_RELEASED, () -> service.credit(caller(), settlement(order, "hold-released")));
    expect(Code.INVALID_REQUEST, () -> service.credit(caller(), settlement(order, null)));
    assertThat(allocations()).isZero();
    assertThat(service.order(caller(), course, order).state()).isEqualTo("RESERVED");
  }

  @Test
  void committedDebitDeliversExactlyOnceAcrossReplayConcurrencyAndRestart() throws Exception {
    UUID pool = provision("0.10");
    var service = service(jdbc, accounting);
    String order = UUID.randomUUID().toString();
    UUID reservation = service.reserve(caller(), reservation(order, pool, student, PACKAGE)).reservation();
    accounting.commit("hold-1", order, student);
    var other = service(database(), accounting);
    var outcomes = race(() -> service.credit(caller(), settlement(order, "hold-1")).state(),
        () -> other.credit(caller(), new Settlement(course, order, reservation, "hold-1")).state());
    assertThat(outcomes).containsOnly("DELIVERED");
    var restarted = service(database(), accounting);
    assertThat(restarted.credit(caller(), settlement(order, "hold-1")).state()).isEqualTo("DELIVERED");
    accounting.commit("hold-2", order, student);
    expect(Code.IDEMPOTENCY_CONFLICT, () -> restarted.credit(caller(), settlement(order, "hold-2")));
    expect(Code.IDEMPOTENCY_CONFLICT, () -> restarted.credit(caller(), new Settlement(course, order, UUID.randomUUID(), "hold-1")));
    assertThat(allocations()).isEqualTo(1);
    var delivered = restarted.order(caller(), course, order);
    assertThat(MarketChannelCommands.credits(delivered.position().deliveredUsd())).isEqualTo(PACKAGE);
    assertThat(MarketChannelCommands.credits(delivered.position().remainingUsd())).isEqualTo(PACKAGE);
    assertThat(service.pool(caller(), course, pool).amounts().deliveredUsd()).isEqualByComparingTo("0.05");
    reconciles();
  }

  @Test
  void purchaseByIndebtedStudentCoversDebtFirstAndProtectsOnlyTheRemainder() {
    new JdbcEconomicLedgerAdapter(jdbc, manager(jdbc)).open(new EconomicLedgerPort.AccountOpening(
        new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student), Instant.EPOCH, new BigDecimal("0.12"),
        "prior-accrued-cost"));
    UUID pool = provision("0.10");
    var service = service(jdbc, accounting);
    String order = UUID.randomUUID().toString();
    service.reserve(caller(), reservation(order, pool, student, PACKAGE));
    accounting.commit("hold-debt", order, student);
    var position = service.credit(caller(), settlement(order, "hold-debt")).position();
    assertThat(MarketChannelCommands.credits(position.deliveredUsd())).isEqualTo(5000);
    assertThat(MarketChannelCommands.credits(position.appliedUsd())).isEqualTo(2000);
    assertThat(MarketChannelCommands.credits(position.remainingUsd())).isEqualTo(3000);
    assertThat(position.restricted()).isFalse();
    reconciles();
  }

  // ---------------------------------------------------------------- reservation guarantee

  @Test
  void frozenBackingBlocksDeliveryKeepsTheReservationAndReactivationDeliversIt() {
    UUID source = teacherSource();
    UUID pool = provision("0.05");
    var service = service(jdbc, accounting);
    String order = UUID.randomUUID().toString();
    service.reserve(caller(), reservation(order, pool, student, PACKAGE));
    backing().change(new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2));
    accounting.commit("hold-frozen", order, student);
    expect(Code.DELIVERY_BLOCKED, () -> service.credit(caller(), settlement(order, "hold-frozen")));
    var blocked = service.pool(caller(), course, pool);
    assertThat(blocked.amounts().reservedUsd()).isEqualByComparingTo("0.05");
    assertThat(blocked.amounts().frozenUsd()).isEqualByComparingTo("0.05");
    assertThat(blocked.amounts().availableUsd()).isZero();
    assertThat(service.order(caller(), course, order).state()).isEqualTo("RESERVED");
    assertThat(allocations()).isZero();
    UUID credential = jdbc.queryForObject("select credential_id from llm.credit_funding_sources where id=?", UUID.class, source);
    backing().change(new FundingBackingPort.Change(context(), source, "ACTIVE", credential, 3, 2));
    assertThat(service.credit(caller(), settlement(order, "hold-frozen")).state()).isEqualTo("DELIVERED");
    assertThat(allocations()).isEqualTo(1);
    reconciles();
  }

  @Test
  void institutionalSubstitutionOfFrozenBackingMakesTheReservationDeliverable() {
    UUID source = teacherSource();
    UUID pool = provision("0.05");
    var service = service(jdbc, accounting);
    String order = UUID.randomUUID().toString();
    service.reserve(caller(), reservation(order, pool, student, PACKAGE));
    backing().change(new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2));
    backing().substitute(new FundingBackingPort.Substitution(context(), source, new BigDecimal("0.10"), 3, 2));
    accounting.commit("hold-substituted", order, student);
    var delivered = service.credit(caller(), settlement(order, "hold-substituted"));
    assertThat(delivered.state()).isEqualTo("DELIVERED");
    assertThat(delivered.position().restricted()).isFalse();
    reconciles();
  }

  @Test
  void deliveredRightsStayProtectedWhenFrozenAndRecoverAfterSubstitution() {
    UUID source = teacherSource();
    UUID pool = provision("0.05");
    var service = service(jdbc, accounting);
    String order = UUID.randomUUID().toString();
    service.reserve(caller(), reservation(order, pool, student, PACKAGE));
    accounting.commit("hold-rights", order, student);
    service.credit(caller(), settlement(order, "hold-rights"));
    backing().change(new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2));
    var frozen = service.order(caller(), course, order).position();
    assertThat(frozen.restricted()).isTrue();
    assertThat(MarketChannelCommands.credits(frozen.remainingUsd())).isEqualTo(PACKAGE);
    backing().substitute(new FundingBackingPort.Substitution(context(), source, new BigDecimal("0.10"), 3, 2));
    var substituted = service.order(caller(), course, order).position();
    assertThat(substituted.restricted()).isFalse();
    assertThat(MarketChannelCommands.credits(substituted.deliveredUsd())).isEqualTo(PACKAGE);
    assertThat(MarketChannelCommands.credits(substituted.remainingUsd())).isEqualTo(PACKAGE);
    assertThat(allocations()).isEqualTo(1);
    reconciles();
  }

  // ---------------------------------------------------------------- cancellation

  @Test
  void cancellationNeedsAVerifiedTerminalNonDebitAndReleasesOnlyOnce() {
    UUID pool = provision("0.05");
    var service = service(jdbc, accounting);
    String order = UUID.randomUUID().toString();
    service.reserve(caller(), reservation(order, pool, student, PACKAGE));
    expect(Code.PAYMENT_UNVERIFIABLE, () -> service.cancel(caller(), settlement(order, null)));
    accounting.hold("hold-pending", order, student);
    expect(Code.PAYMENT_HELD, () -> service.cancel(caller(), settlement(order, "hold-pending")));
    accounting.commit("hold-paid", order, student);
    expect(Code.PAYMENT_COMMITTED, () -> service.cancel(caller(), settlement(order, "hold-paid")));
    assertThat(poolReserved(pool)).isEqualByComparingTo("0.05");
    accounting.release("hold-released", order, student);
    assertThat(service.cancel(caller(), settlement(order, "hold-released")).state()).isEqualTo("CANCELLED");
    assertThat(service.cancel(caller(), settlement(order, "hold-released")).state()).isEqualTo("CANCELLED");
    assertThat(poolReserved(pool)).isZero();
    assertThat(service.pool(caller(), course, pool).amounts().availableUsd()).isEqualByComparingTo("0.05");
    expect(Code.ORDER_STATE_CONFLICT, () -> service.credit(caller(), settlement(order, "hold-paid")));
    assertThat(allocations()).isZero();
    reconciles();
  }

  @Test
  void deliveredOrderCannotBeCancelledAndUnknownHoldResolvesByOrderOnly() {
    UUID pool = provision("0.10");
    var service = service(jdbc, accounting);
    String delivered = UUID.randomUUID().toString();
    service.reserve(caller(), reservation(delivered, pool, student, PACKAGE));
    accounting.commit("hold-d", delivered, student);
    service.credit(caller(), settlement(delivered, "hold-d"));
    expect(Code.ALREADY_DELIVERED, () -> service.cancel(caller(), settlement(delivered, "hold-d")));
    String neverCharged = UUID.randomUUID().toString();
    service.reserve(caller(), reservation(neverCharged, pool, student, PACKAGE));
    accounting.release("hold-never", neverCharged, student);
    assertThat(service.cancel(caller(), settlement(neverCharged, null)).state()).isEqualTo("CANCELLED");
    reconciles();
  }

  // ---------------------------------------------------------------- closure

  @Test
  void anIncorrectPackageOnAnEmptyOpenPoolIsRecoveredByClosureAndANewOffer() {
    UUID pool = provision("0.10");
    var service = service(jdbc, accounting);
    assertThat(service.pool(caller(), course, pool).state()).isEqualTo("OPEN");
    assertThat(count("credit_market_orders")).isZero();
    assertThat(poolReserved(pool)).isZero();
    assertThatThrownBy(() -> core(jdbc).bindPackage(binding(pool, 10000)))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException.class);

    var closed = service.close(caller(), course, pool);
    assertThat(closed.state()).isEqualTo("CLOSED");
    assertThat(closed.closure().pending()).isFalse();
    assertThat(closed.closure().releasedUsd()).isEqualByComparingTo("0.10");
    assertThat(service.close(caller(), course, pool).closure().releasedUsd()).isZero();
    expect(Code.CAPACITY_POOL_CLOSED, () -> service.reserve(caller(),
        reservation(UUID.randomUUID().toString(), pool, student, PACKAGE)));

    String correctedOffer = "5678";
    UUID replacement = core(jdbc).configureCap(new MarketCapacityPort.Cap(
        context(), correctedOffer, "DIRECT_PURCHASE", new BigDecimal("0.10"), 0));
    core(jdbc).bindPackage(new MarketCapacityPort.PackageBinding(context(), replacement, correctedOffer, 10000, 1));
    var linked = service.link(caller(), new MarketChannelCommands.PoolLink(course, correctedOffer, 10000));
    assertThat(linked.pool()).isNotEqualTo(pool);
    assertThat(linked.state()).isEqualTo("OPEN");
    assertThat(linked.packageCredits()).isEqualTo(10000);
    assertThat(linked.packagesAvailable()).isEqualTo(1);
    assertThat(service.link(caller(), new MarketChannelCommands.PoolLink(course, OFFER, PACKAGE)).state())
        .isEqualTo("CLOSED");
    assertThat(service.reserve(caller(), new Reservation(course, UUID.randomUUID().toString(),
        correctedOffer, replacement, student, 10000)).state()).isEqualTo("RESERVED");
    assertThat(count("credit_market_orders")).isEqualTo(1);
    assertThat(allocations()).isZero();
    reconciles();
  }

  @Test
  void closureStopsSalesKeepsCommitmentsAndBecomesEffectiveOnlyWhenResolved() {
    UUID pool = provision("0.10");
    var service = service(jdbc, accounting);
    String order = UUID.randomUUID().toString();
    service.reserve(caller(), reservation(order, pool, student, PACKAGE));
    var requested = service.close(caller(), course, pool);
    assertThat(requested.state()).isEqualTo("CLOSING");
    assertThat(requested.closure().pending()).isTrue();
    assertThat(requested.closure().releasedUsd()).isEqualByComparingTo("0.05");
    assertThat(requested.amounts().reservedUsd()).isEqualByComparingTo("0.05");
    expect(Code.CAPACITY_POOL_CLOSED, () -> service.reserve(caller(),
        reservation(UUID.randomUUID().toString(), pool, student, PACKAGE)));
    var again = service.close(caller(), course, pool);
    assertThat(again.state()).isEqualTo("CLOSING");
    assertThat(again.closure().releasedUsd()).isZero();
    accounting.commit("hold-close", order, student);
    assertThat(service.credit(caller(), settlement(order, "hold-close")).state()).isEqualTo("DELIVERED");
    var effective = service.close(caller(), course, pool);
    assertThat(effective.state()).isEqualTo("CLOSED");
    assertThat(effective.closure().pending()).isFalse();
    assertThat(effective.closure().releasedUsd()).isZero();
    assertThat(service.close(caller(), course, pool).state()).isEqualTo("CLOSED");
    assertThat(jdbc.queryForObject("select count(*) from llm.credit_commands where operation='market.cap.close-request'"
        + " and course_cohort_id=?", Integer.class, course)).isEqualTo(2);
    reconciles();
  }

  @Test
  void closureKeepsFrozenFreeCapacityUntilItsBackingIsReactivated() {
    UUID source = teacherSource();
    UUID pool = provision("0.05");
    var service = service(jdbc, accounting);
    backing().change(new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2));
    var frozen = service.close(caller(), course, pool);
    assertThat(frozen.closure().releasedUsd()).isZero();
    assertThat(frozen.state()).isEqualTo("CLOSING");
    assertThat(frozen.amounts().frozenUsd()).isEqualByComparingTo("0.05");
    assertThat(frozen.amounts().allocatedUsd()).isEqualByComparingTo("0.05");
    UUID credential = jdbc.queryForObject("select credential_id from llm.credit_funding_sources where id=?", UUID.class, source);
    backing().change(new FundingBackingPort.Change(context(), source, "ACTIVE", credential, 3, 2));
    var effective = service.close(caller(), course, pool);
    assertThat(effective.closure().releasedUsd()).isEqualByComparingTo("0.05");
    assertThat(effective.state()).isEqualTo("CLOSED");
    reconciles();
  }

  @Test
  void cancellationDuringClosureReleasesTheReturnedCapacityOnTheNextRequest() {
    UUID pool = provision("0.05");
    var service = service(jdbc, accounting);
    String order = UUID.randomUUID().toString();
    service.reserve(caller(), reservation(order, pool, student, PACKAGE));
    assertThat(service.close(caller(), course, pool).closure().releasedUsd()).isZero();
    accounting.release("hold-cancel", order, student);
    service.cancel(caller(), settlement(order, "hold-cancel"));
    var effective = service.close(caller(), course, pool);
    assertThat(effective.state()).isEqualTo("CLOSED");
    assertThat(effective.closure().releasedUsd()).isEqualByComparingTo("0.05");
    assertThat(jdbc.queryForObject("select coalesce(sum(allocated_usd),0) from llm.credit_lot_positions where cap_id=?",
        BigDecimal.class, pool)).isZero();
    expect(Code.CAPACITY_POOL_NOT_FOUND, () -> service.close(caller(), course, UUID.randomUUID()));
    reconciles();
  }

  @Test
  void closureRacingReservationEitherRejectsTheOrderOrKeepsItsCommitment() throws Exception {
    UUID pool = provision("0.05");
    var closing = service(jdbc, accounting);
    var buying = service(database(), accounting);
    String order = UUID.randomUUID().toString();
    var outcomes = race(() -> closing.close(caller(), course, pool).state(),
        () -> buying.reserve(caller(), reservation(order, pool, student, PACKAGE)).state());
    if ("RESERVED".equals(outcomes.getLast())) {
      assertThat(poolReserved(pool)).isEqualByComparingTo("0.05");
      assertThat(closing.pool(caller(), course, pool).state()).isEqualTo("CLOSING");
    } else {
      assertThat(outcomes.getLast()).isEqualTo(Code.CAPACITY_POOL_CLOSED.name());
      assertThat(count("credit_market_orders")).isZero();
      assertThat(closing.pool(caller(), course, pool).state()).isEqualTo("CLOSED");
    }
    reconciles();
  }

  @Test
  void closureRacingDeliveryNeverReleasesOrDeliversTheSameCapacityTwice() throws Exception {
    UUID pool = provision("0.05");
    var service = service(jdbc, accounting);
    var other = service(database(), accounting);
    String order = UUID.randomUUID().toString();
    service.reserve(caller(), reservation(order, pool, student, PACKAGE));
    accounting.commit("hold-race", order, student);
    var outcomes = race(() -> service.close(caller(), course, pool).state(),
        () -> other.credit(caller(), settlement(order, "hold-race")).state());
    assertThat(outcomes.getLast()).isEqualTo("DELIVERED");
    assertThat(service.close(caller(), course, pool).state()).isEqualTo("CLOSED");
    assertThat(allocations()).isEqualTo(1);
    assertThat(jdbc.queryForObject("select coalesce(sum(allocated_usd),0) from llm.credit_lot_positions where cap_id=?",
        BigDecimal.class, pool)).isZero();
    reconciles();
  }

  @Test
  void exactlyOnePackageIsEnforcedAndMarketCannotDefineOrRedefineIt() {
    UUID pool = provisionLegacy("0.20");
    var service = service(jdbc, accounting);
    expect(Code.PACKAGE_NOT_CONFIGURED, () -> service.link(caller(), new MarketChannelCommands.PoolLink(course, OFFER, PACKAGE)));
    expect(Code.PACKAGE_NOT_CONFIGURED, () -> service.reserve(caller(), reservation(UUID.randomUUID().toString(), pool, student, PACKAGE)));
    assertThat(count("credit_market_orders")).isZero();
    var definition = binding(pool, PACKAGE);
    UUID command = core(jdbc).bindPackage(definition);
    assertThat(core(database()).bindPackage(definition)).isEqualTo(command);
    core(jdbc).bindPackage(binding(pool, PACKAGE));
    long commands = count("credit_commands");
    for (long size : new long[]{7000, 10000}) {
      expect(Code.PACKAGE_MISMATCH, () -> service.link(caller(), new MarketChannelCommands.PoolLink(course, OFFER, size)));
      expect(Code.PACKAGE_MISMATCH, () -> service.reserve(caller(), reservation(UUID.randomUUID().toString(), pool, student, size)));
      assertThatThrownBy(() -> core(jdbc).bindPackage(binding(pool, size)))
          .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException.class);
    }
    for (long size : new long[]{0, -10, 1, 5001, Long.MAX_VALUE, 10000000000000L}) {
      expect(Code.INVALID_REQUEST, () -> service.reserve(caller(), reservation(UUID.randomUUID().toString(), pool, student, size)));
      assertThatThrownBy(() -> binding(pool, size)).isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionAmountException.class);
    }
    assertThat(count("credit_commands")).isEqualTo(commands);
    assertThat(count("credit_market_orders")).isZero();
    assertThat(poolReserved(pool)).isZero();
    var order = reservation(UUID.randomUUID().toString(), pool, student, PACKAGE);
    assertThat(service.reserve(caller(), order).state()).isEqualTo("RESERVED");
    expect(Code.IDEMPOTENCY_CONFLICT, () -> service.reserve(caller(),
        new Reservation(course, order.order(), "5678", pool, student, PACKAGE)));
    assertThat(service.link(caller(), new MarketChannelCommands.PoolLink(course, OFFER, PACKAGE)).packageCredits()).isEqualTo(PACKAGE);
    assertThatThrownBy(() -> jdbc.update("update llm.credit_market_caps set package_credits=10000 where id=?", pool))
        .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    reconciles();
  }

  @Test
  void concurrentDefinitionsAndReservationSerializeWithTheSameCohortLock() throws Exception {
    UUID pool = provisionLegacy("0.05");
    long before = count("credit_commands");
    var definition = binding(pool, PACKAGE);
    var outcomes = race(() -> core(jdbc).bindPackage(definition).toString(),
        () -> core(database()).bindPackage(definition).toString());
    assertThat(outcomes.getFirst()).isEqualTo(outcomes.getLast());
    assertThat(count("credit_commands")).isEqualTo(before + 1);
    var service = service(jdbc, accounting);
    var replay = race(() -> { core(jdbc).bindPackage(binding(pool, PACKAGE)); return "ok"; },
        () -> service.reserve(caller(), reservation(UUID.randomUUID().toString(), pool, student, PACKAGE)).state());
    assertThat(replay).containsExactly("ok", "RESERVED");
    assertThatThrownBy(() -> core(database()).bindPackage(binding(pool, 10000)))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException.class);
    reconciles();
  }

  @Test
  void differentConcurrentFirstDefinitionsHaveOnlyOneWinner() throws Exception {
    UUID pool = provisionLegacy("0.10");
    var outcomes = race(() -> bindOutcome(pool, PACKAGE), () -> bindOutcome(pool, 10000));
    assertThat(outcomes).containsExactlyInAnyOrder("bound", "conflict");
    assertThat(new JdbcMarketChannel(jdbc, manager(jdbc)).packageCredits(caller().scope(course), pool))
        .hasValueSatisfying(size -> assertThat(size).isIn(PACKAGE, 10000L));
    assertThat(count("credit_market_orders")).isZero();
    reconciles();
  }

  private String bindOutcome(UUID pool, long size) {
    try {
      core(database()).bindPackage(binding(pool, size));
      return "bound";
    } catch (ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException conflict) {
      return "conflict";
    }
  }

  @Test
  void firstBindingRacingReservationOrClosureCannotSellAnUndefinedPackage() throws Exception {
    UUID pool = provisionLegacy("0.05");
    var service = service(jdbc, accounting);
    var outcomes = race(() -> { core(database()).bindPackage(binding(pool, PACKAGE)); return "bound"; },
        () -> service.reserve(caller(), reservation(UUID.randomUUID().toString(), pool, student, PACKAGE)).state());
    assertThat(outcomes.getFirst()).isEqualTo("bound");
    assertThat(outcomes.getLast()).isIn("RESERVED", Code.PACKAGE_NOT_CONFIGURED.name());
    var closed = race(() -> { core(database()).bindPackage(binding(pool, PACKAGE)); return "bound"; },
        () -> service.close(caller(), course, pool).state());
    assertThat(closed.getFirst()).isEqualTo("bound");
    assertThat(closed.getLast()).isIn("CLOSING", "CLOSED");
    reconciles();
  }

  @Test
  void frozenBeforeReservationCannotSellAndSubstitutionClosesRestrictedFreeCapacity() {
    UUID source = teacherSource();
    UUID pool = provision("0.05");
    var service = service(jdbc, accounting);
    backing().change(new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2));
    assertThat(service.reserve(caller(), reservation(UUID.randomUUID().toString(), pool, student, PACKAGE)).state()).isEqualTo("REJECTED");
    assertThat(service.close(caller(), course, pool).state()).isEqualTo("CLOSING");
    backing().substitute(new FundingBackingPort.Substitution(context(), source, new BigDecimal("0.10"), 3, 2));
    assertThat(service.close(caller(), course, pool).state()).isEqualTo("CLOSED");
    assertThat(allocations()).isZero();
    reconciles();
  }

  @Test
  void cancellationRacingDeliveryNeverReleasesAndDeliversTheSameCapacity() throws Exception {
    UUID pool = provision("0.05");
    var service = service(jdbc, accounting);
    var other = service(database(), accounting);
    String order = UUID.randomUUID().toString();
    service.reserve(caller(), reservation(order, pool, student, PACKAGE));
    accounting.commit("terminal-commit", order, student);
    var outcomes = race(() -> service.cancel(caller(), settlement(order, "terminal-commit")).state(),
        () -> other.credit(caller(), settlement(order, "terminal-commit")).state());
    assertThat(outcomes.getFirst()).isIn(Code.PAYMENT_COMMITTED.name(), Code.ALREADY_DELIVERED.name());
    assertThat(outcomes.getLast()).isEqualTo("DELIVERED");
    assertThat(allocations()).isEqualTo(1);
    reconciles();
  }

  @Test
  void firstDefinitionRacingClosureCannotReopenOrFundTheClosedPool() throws Exception {
    UUID pool = provisionLegacy("0.05");
    var service = service(jdbc, accounting);
    var outcomes = race(() -> { core(database()).bindPackage(binding(pool, PACKAGE)); return "bound"; },
        () -> service.close(caller(), course, pool).state());
    assertThat(outcomes.getFirst()).isIn("bound", Code.CAPACITY_POOL_CLOSED.name());
    assertThat(outcomes.getLast()).isEqualTo("CLOSED");
    assertThat(service.pool(caller(), course, pool).amounts().allocatedUsd()).isZero();
    assertThat(count("credit_market_orders")).isZero();
    reconciles();
  }

  @Test
  void orderLockProtectsAgainstContradictoryFakeEvidenceDuringCancellationAndDelivery() throws Exception {
    UUID pool = provision("0.05");
    var service = service(jdbc, accounting);
    var other = service(database(), accounting);
    String order = UUID.randomUUID().toString();
    service.reserve(caller(), reservation(order, pool, student, PACKAGE));
    // Deliberately inconsistent test authority, NOT a valid Accounting saga:
    // even if both checks pass, the durable order lock must allow only one effect.
    accounting.commit("fake-conflicting-commit", order, student);
    accounting.release("fake-conflicting-release", order, student);
    var outcomes = race(() -> service.cancel(caller(), settlement(order, "fake-conflicting-release")).state(),
        () -> other.credit(caller(), settlement(order, "fake-conflicting-commit")).state());
    String finalState = service.order(caller(), course, order).state();
    assertThat(finalState).isIn("CANCELLED", "DELIVERED");
    assertThat(poolReserved(pool)).isZero();
    if ("DELIVERED".equals(finalState)) {
      assertThat(outcomes).containsExactly(Code.ALREADY_DELIVERED.name(), "DELIVERED");
      assertThat(allocations()).isEqualTo(1);
      assertThat(service.pool(caller(), course, pool).amounts().availableUsd()).isZero();
    } else {
      assertThat(outcomes).containsExactly("CANCELLED", Code.ORDER_STATE_CONFLICT.name());
      assertThat(allocations()).isZero();
      assertThat(service.pool(caller(), course, pool).amounts().availableUsd()).isEqualByComparingTo("0.05");
    }
    reconciles();
  }

  // ---------------------------------------------------------------- teacher provisioning and Accounting adapter

  @Test
  void teacherProvisionsTheOfferPoolOnceFromCourseCapacityAndMercadoLinksIt() {
    var teacher = new MarketPoolProvisioningService(core(jdbc), new JdbcMarketChannel(jdbc, manager(jdbc)));
    var intent = context();
    var provisioned = teacher.provision(intent, OFFER, PACKAGE, 2);
    assertThat(provisioned.packagesAvailable()).isEqualTo(2);
    var linked = service(jdbc, accounting).link(caller(), new MarketChannelCommands.PoolLink(course, OFFER, PACKAGE));
    assertThat(linked.pool()).isEqualTo(provisioned.pool());
    assertThat(linked.packagesAvailable()).isEqualTo(2);
    assertThat(teacher.provision(intent, OFFER, PACKAGE, 2).pool()).isEqualTo(provisioned.pool());
    assertThatThrownBy(() -> teacher.provision(context(), OFFER, PACKAGE, 9))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException.class);
    assertThatThrownBy(() -> teacher.provision(context(), OFFER, PACKAGE * 2, 2))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException.class);
    assertThat(count("credit_market_caps")).isEqualTo(1);
    // A pool never exceeds the course's own capacity (1 USD = 20 packages of 5000 credits).
    assertThatThrownBy(() -> teacher.provision(context(), "5678", PACKAGE, 1000)).isInstanceOf(IllegalStateException.class);
    assertThat(count("credit_market_caps")).isEqualTo(1);
    var unmanaged = new FundingRequestPort.Context(new CreditProvenancePort.Checkpoint(
        new CreditProvenancePort.Scope(organization, UUID.randomUUID()), "e", "request", TRACE), actor, UUID.randomUUID());
    assertThatThrownBy(() -> teacher.provision(unmanaged, OFFER, PACKAGE, 2)).isInstanceOf(IllegalStateException.class);
    reconciles();
  }

  @Test
  void resumesTheExactLegacyAuthorizationWithoutFundingAgain() {
    var approval = context();
    var core = core(jdbc);
    UUID pool = core.configureCap(new MarketCapacityPort.Cap(approval, OFFER, "DIRECT_PURCHASE", new BigDecimal("0.10"), 0));
    var teacher = new MarketPoolProvisioningService(core, new JdbcMarketChannel(jdbc, manager(jdbc)));
    assertThatThrownBy(() -> teacher.provision(approval, OFFER, PACKAGE, 3))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException.class);
    assertThat(teacher.provision(approval, OFFER, PACKAGE, 2).pool()).isEqualTo(pool);
    assertThat(teacher.provision(approval, OFFER, PACKAGE, 2).amounts().availableUsd()).isEqualByComparingTo("0.10");
    reconciles();
  }

  @Test
  void committedOrderClosesOnceEvenAfterRestartAndNeverDelivers() {
    UUID pool = provision("0.05");
    String order = UUID.randomUUID().toString();
    String hold = UUID.randomUUID().toString();
    var first = service(jdbc, accounting);
    first.reserve(caller(), reservation(order, pool, student, PACKAGE));
    expect(Code.PAYMENT_UNVERIFIABLE, () -> first.closeUndelivered(caller(), course, order, hold, "blocked"));
    accounting.commit(hold, order, student);
    var proof = first.closeUndelivered(caller(), null, order, hold, "blocked");
    assertThat(proof.kind()).isEqualTo("CLOSED_UNDELIVERED");
    var restarted = service(database(), null);
    assertThat(restarted.closeUndelivered(caller(), course, order, hold, "blocked")).isEqualTo(proof);
    assertThatThrownBy(() -> restarted.closeUndelivered(caller(), course, order, hold, "changed"))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException.class);
    expect(Code.ORDER_CLOSED, () -> restarted.credit(caller(), settlement(order, hold)));
    assertThat(poolReserved(pool)).isZero();
    assertThat(allocations()).isZero();
    reconciles();
  }

  @Test
  void closeAndDeliveryHaveExactlyOneWinner() throws Exception {
    UUID pool = provision("0.05");
    String order = UUID.randomUUID().toString();
    String hold = UUID.randomUUID().toString();
    var first = service(jdbc, accounting);
    first.reserve(caller(), reservation(order, pool, student, PACKAGE));
    accounting.commit(hold, order, student);
    var outcomes = race(() -> first.closeUndelivered(caller(), course, order, hold, "blocked").kind(),
        () -> service(database(), accounting).credit(caller(), settlement(order, hold)).state());
    assertThat(outcomes).isIn(List.of("CLOSED_UNDELIVERED", "ORDER_CLOSED"),
        List.of("ORDER_ALREADY_DELIVERED", "DELIVERED"));
    reconciles();
  }

  @Test
  void explicitActivationReconcilesTheTrackingCheckpointAndReplays() throws Exception {
    jdbc.update("update llm.credit_economy_cohorts set mode='TRACKING',transition_reference=null where course_cohort_id=?", course);
    var adapter = new JdbcManagedCredits(jdbc, manager(jdbc), new ObjectMapper());
    var activation = new ManagedCreditPort.Activation(context(), "approved-test-cut", "frontend-smoke", "rollout", 1);
    var independent = database();
    var second = new JdbcManagedCredits(independent, manager(independent), new ObjectMapper());
    var outcomes = race(() -> adapter.activate(activation).toString(), () -> second.activate(activation).toString());
    assertThat(outcomes).containsOnly(adapter.activate(activation).toString());
    assertThat(jdbc.queryForObject("select mode from llm.credit_economy_cohorts where course_cohort_id=?", String.class, course))
        .isEqualTo("MANAGED");
    assertThat(jdbc.queryForObject("select attribution_ready from llm.credit_economy_cohorts where course_cohort_id=?",
        Boolean.class, course)).isTrue();
    reconciles();
  }

  @Test
  void trackingReservationMustDrainBeforeManagedActivationAndDispatch() {
    jdbc.update("update llm.credit_economy_cohorts set mode='TRACKING',transition_reference=null where course_cohort_id=?", course);
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, manager(jdbc));
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    ledger.open(new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, BigDecimal.ZERO, "activation-fixture"));
    var legacy = ledger.reserve(fixedOperation(account), Duration.ofMinutes(1));
    var independent = database();
    var admin = new JdbcManagedCredits(independent, manager(independent), new ObjectMapper());
    var activation = new ManagedCreditPort.Activation(context(), "approved-test-cut", "frontend-smoke", "rollout", 1);
    assertThatThrownBy(() -> admin.activate(activation)).isInstanceOf(IllegalStateException.class);
    assertThat(admin.readiness(activation.context().checkpoint().scope()).mode()).isEqualTo("TRACKING");
    ledger.release(legacy.claim());
    admin.activate(activation);
    new TransactionTemplate(manager(jdbc)).executeWithoutResult(status -> {
      jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?::text,0))", Object.class, course);
      var journal = new CreditLedgerJournal(jdbc);
      assertThatThrownBy(() -> journal.requireFixedBacking(course, UUID.randomUUID(), new BigDecimal("0.02")))
          .isInstanceOfSatisfying(EconomicFailure.class,
              error -> assertThat(error.reason()).isEqualTo(EconomicFailure.Reason.INSUFFICIENT_BALANCE));
    });
    var managed = ledger.reserve(fixedOperation(account), Duration.ofMinutes(1));
    var attempt = new EconomicLedgerPort.Attempt(UUID.randomUUID(), 1, new EconomicLedgerPort.Target("fake", "fake", null), null);
    assertThat(ledger.authorize(managed.claim(), attempt)).isTrue();
    reconciles();
  }

  private LogicalOperation fixedOperation(EconomicAccount account) {
    return new LogicalOperation(new LogicalOperation.Key("test-service", "tutor", UUID.randomUUID(), "a".repeat(64)),
        account, new LogicalOperation.Terms(ModelFunction.TUTOR, "test-fixed", new BigDecimal("0.02")),
        new LogicalOperation.Trace("activation-fixture", TRACE), new AiCallAttribution(AiCallDomain.TUTOR, course, student));
  }

  @Test
  void managedActivationRejectsWrongTenantAndCheckpointWithoutChangingTracking() {
    jdbc.update("update llm.credit_economy_cohorts set mode='TRACKING',transition_reference=null where course_cohort_id=?", course);
    var adapter = new JdbcManagedCredits(jdbc, manager(jdbc), new ObjectMapper());
    var foreign = new CreditProvenancePort.Scope(UUID.randomUUID(), course);
    assertThatThrownBy(() -> adapter.readiness(foreign)).isInstanceOf(java.util.NoSuchElementException.class);
    assertThatThrownBy(() -> adapter.activate(new ManagedCreditPort.Activation(context(), "wrong-checkpoint",
        "compatible-writers", "test rollout", 1))).isInstanceOf(IllegalStateException.class);
    assertThat(adapter.readiness(context().checkpoint().scope()).mode()).isEqualTo("TRACKING");
    reconciles();
  }

  @Test
  void managedActivationOnAStaleOrFutureVersionIsRejectedAndKeepsTracking() {
    jdbc.update("update llm.credit_economy_cohorts set mode='TRACKING',transition_reference=null where course_cohort_id=?", course);
    var adapter = new JdbcManagedCredits(jdbc, manager(jdbc), new ObjectMapper());
    long current = adapter.readiness(context().checkpoint().scope()).version();
    // The diagnosis the admin read is the only version that may activate: an older or newer one is a conflict.
    for (long other : new long[] {current - 1, current + 1}) {
      assertThatThrownBy(() -> adapter.activate(new ManagedCreditPort.Activation(context(), "approved-test-cut",
          "frontend-smoke", "rollout", other))).as(Long.toString(other))
          .isInstanceOf(IllegalStateException.class).hasStackTraceContaining("version conflict");
    }
    var state = adapter.readiness(context().checkpoint().scope());
    assertThat(state.mode()).isEqualTo("TRACKING");
    assertThat(state.version()).isEqualTo(current);
    assertThat(jdbc.queryForObject("select transition_reference is null from llm.credit_economy_cohorts"
        + " where course_cohort_id=?", Boolean.class, course)).isTrue();
    reconciles();
  }

  @Test
  void managedActivationRequiresApprovedFinancialBacking() {
    UUID unfunded = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?)", unfunded, organization);
    jdbc.queryForObject("select llm.credit_import_cohort(?,?,?,'checkpoint-test',?)", Object.class, unfunded, organization,
        "approved-test-cut", TRACE);
    var scope = new CreditProvenancePort.Scope(organization, unfunded);
    var context = new FundingRequestPort.Context(new CreditProvenancePort.Checkpoint(scope, "approved-evidence", "request", TRACE),
        actor, UUID.randomUUID());
    var adapter = new JdbcManagedCredits(jdbc, manager(jdbc), new ObjectMapper());
    assertThat(adapter.readiness(scope).backed()).isFalse();
    assertThatThrownBy(() -> adapter.activate(new ManagedCreditPort.Activation(context, "approved-test-cut",
        "compatible-writers", "test rollout", 1))).isInstanceOf(IllegalStateException.class);
    assertThat(adapter.readiness(scope).mode()).isEqualTo("TRACKING");
  }

  @Test
  void withdrawnPurchaseDoesNotReappearWhenRemainingTeacherBackingIsReplaced() {
    UUID source = teacherSource("0.80", "0.80");
    grant(student, "0.60");
    var channel = new JdbcMarketChannel(jdbc, manager(jdbc));
    var teacher = new MarketPoolProvisioningService(core(jdbc), channel);
    UUID pool = teacher.provision(context(), OFFER, 40000, 1).pool();
    String order = UUID.randomUUID().toString();
    String hold = UUID.randomUUID().toString();
    var market = service(jdbc, accounting);
    var caller = new Caller("mercado-integration", organization, "b8-request", TRACE);
    market.reserve(caller, reservation(order, pool, student, 40000));
    accounting.commitFor(hold, order, student, OFFER, 40000);
    market.credit(caller, settlement(order, hold));
    backing().change(new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2));
    var query = new JdbcCreditEconomyQueries(jdbc, manager(jdbc));
    var frozen = query.student(context().checkpoint().scope(), student);
    assertThat(frozen.balance().assigned()).isEqualTo("100000.000");
    assertThat(frozen.balance().usable()).isEqualTo("20000.000");
    assertThat(frozen.restrictions().frozenUnreserved()).isEqualTo("80000.000");
    assertThat(frozen.breakdown()).anySatisfy(row -> {
      assertThat(row.acquisition()).isEqualTo("FREE");
      assertThat(row.frozen()).isEqualTo("40000.000");
    });
    assertThat(frozen.purchases()).singleElement().satisfies(purchase -> assertThat(purchase.eligible()).isTrue());
    var approval = context();
    String unrelatedHold = UUID.randomUUID().toString();
    accounting.commitFor(unrelatedHold, order, student, OFFER, 40000);
    expect(Code.PAYMENT_EVIDENCE_MISMATCH, () -> market.withdraw(approval, order, unrelatedHold, "lost backing"));
    var proof = market.withdraw(approval, order, hold, "lost backing");
    assertThat(service(database(), null).withdraw(approval, order, hold, "lost backing")).isEqualTo(proof);
    expect(Code.ORDER_CLOSED, () -> market.credit(caller, settlement(order, hold)));
    var withdrawn = query.student(context().checkpoint().scope(), student);
    assertThat(withdrawn.balance().usable()).isEqualTo("20000.000");
    assertThat(withdrawn.restrictions().frozenUnreserved()).isEqualTo("40000.000");
    assertThat(withdrawn.purchases()).singleElement().satisfies(purchase -> {
      assertThat(purchase.delivered()).isEqualTo("40000.000");
      assertThat(purchase.withdrawn()).isEqualTo("40000.000");
      assertThat(purchase.eligible()).isFalse();
    });
    backing().substitute(new FundingBackingPort.Substitution(context(), source, new BigDecimal("0.40"), 3, 2));
    assertThat(query.student(context().checkpoint().scope(), student).balance().usable()).isEqualTo("60000.000");
    assertThat(market.order(caller, course, order).position().withdrawnUsd()).isEqualByComparingTo("0.40");
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, manager(jdbc));
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    ledger.open(new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, BigDecimal.ZERO, "withdrawal-fixture"));
    var aboveRemaining = new LogicalOperation(new LogicalOperation.Key("test-service", "tutor", UUID.randomUUID(), "a".repeat(64)),
        account, new LogicalOperation.Terms(ModelFunction.TUTOR, "test-fixed", new BigDecimal("0.6001")),
        new LogicalOperation.Trace("withdrawal-fixture", TRACE), new AiCallAttribution(AiCallDomain.TUTOR, course, student));
    assertThatThrownBy(() -> ledger.reserve(aboveRemaining, Duration.ofMinutes(1)))
        .isInstanceOf(EconomicFailure.class);
    reconciles();
  }

  @Test
  void twoInstitutionalWithdrawalDecisionsHaveOneWinner() throws Exception {
    UUID source = teacherSource();
    UUID pool = provision("0.05");
    String order = UUID.randomUUID().toString();
    String hold = UUID.randomUUID().toString();
    var market = service(jdbc, accounting);
    var principal = new Caller("mercado-integration", organization, "b8-request", TRACE);
    market.reserve(principal, reservation(order, pool, student, PACKAGE));
    accounting.commit(hold, order, student);
    market.credit(principal, settlement(order, hold));
    backing().change(new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2));
    var first = context();
    var second = context();
    var outcomes = race(() -> market.withdraw(first, order, hold, "first approval").kind(),
        () -> service(database(), accounting).withdraw(second, order, hold, "other approval").kind());
    assertThat(outcomes).containsExactlyInAnyOrder("WITHDRAWN_AFTER_DELIVERY", "ORDER_CLOSED");
    assertThat(jdbc.queryForObject("select count(*) from llm.credit_market_order_dispositions where course_cohort_id=?",
        Integer.class, course)).isEqualTo(1);
    reconciles();
  }

  @Test
  void deliveredPurchaseThatCoveredHistoricalDebtCannotBeWithdrawn() {
    UUID source = teacherSource();
    new JdbcEconomicLedgerAdapter(jdbc, manager(jdbc)).open(new EconomicLedgerPort.AccountOpening(
        new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student), Instant.EPOCH, new BigDecimal("0.12"),
        "prior-accrued-cost"));
    UUID pool = provision("0.05");
    String order = UUID.randomUUID().toString();
    String hold = UUID.randomUUID().toString();
    var market = service(jdbc, accounting);
    var principal = new Caller("mercado-integration", organization, "b8-request", TRACE);
    market.reserve(principal, reservation(order, pool, student, PACKAGE));
    accounting.commit(hold, order, student);
    market.credit(principal, settlement(order, hold));
    backing().change(new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2));
    expect(Code.ORDER_NOT_WITHDRAWABLE, () -> market.withdraw(context(), order, hold, "prior consumption"));
    expect(Code.ORDER_NOT_FOUND, () -> market.disposition(principal, course, order));
    reconciles();
  }

  @Test
  void mixedBackingMustBeEntirelyFrozenBeforeWithdrawal() {
    UUID source = teacherSource("0.10", "0.8750");
    UUID pool = provision("0.05");
    var purchase = deliveredPurchase(pool);
    backing().change(new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2));
    expect(Code.ORDER_NOT_WITHDRAWABLE, () -> purchase.market().withdraw(context(), purchase.order(), purchase.hold(), "mixed backing"));
    reconciles();
  }

  @Test
  void withdrawalRejectsAReservedAndThenPartiallyConsumedPurchase() {
    UUID source = teacherSource();
    var purchase = deliveredPurchase(provision("0.05"));
    var ledger = new JdbcEconomicLedgerAdapter(jdbc, manager(jdbc));
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    ledger.open(new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, BigDecimal.ZERO, "withdrawal-fixture"));
    var command = new LogicalOperation(new LogicalOperation.Key("test-service", "tutor", UUID.randomUUID(), "a".repeat(64)),
        account, new LogicalOperation.Terms(ModelFunction.TUTOR, "test-fixed", new BigDecimal("0.12")),
        new LogicalOperation.Trace("withdrawal-fixture", TRACE), new AiCallAttribution(AiCallDomain.TUTOR, course, student));
    var reserved = ledger.reserve(command, Duration.ofMinutes(1));
    var attempt = new EconomicLedgerPort.Attempt(UUID.randomUUID(), 1, new EconomicLedgerPort.Target("fake", "fake", null), null);
    ledger.authorize(reserved.claim(), attempt);
    backing().change(new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2));
    expect(Code.ORDER_NOT_WITHDRAWABLE, () -> purchase.market().withdraw(context(), purchase.order(), purchase.hold(), "reserved"));
    ledger.record(attempt.id(), new PhysicalEvidence(PhysicalEvidence.Outcome.VALID, TokenUsage.unknown(), 10));
    ledger.confirm(reserved.claim(), attempt.id());
    expect(Code.ORDER_NOT_WITHDRAWABLE, () -> purchase.market().withdraw(context(), purchase.order(), purchase.hold(), "partially spent"));
    assertThat(purchase.market().order(new Caller("mercado-integration", organization, "b8-request", TRACE), course, purchase.order())
        .position().appliedUsd()).isEqualByComparingTo("0.02");
    reconciles();
  }

  private DeliveredPurchase deliveredPurchase(UUID pool) {
    String order = UUID.randomUUID().toString();
    String hold = UUID.randomUUID().toString();
    var market = service(jdbc, accounting);
    var principal = new Caller("mercado-integration", organization, "b8-request", TRACE);
    market.reserve(principal, reservation(order, pool, student, PACKAGE));
    accounting.commit(hold, order, student);
    market.credit(principal, settlement(order, hold));
    return new DeliveredPurchase(market, order, hold);
  }

  private record DeliveredPurchase(MarketCreditChannelService market, String order, String hold) { }

  @Test
  void accountingAdapterDeliversOnlyACommittedHoldOfTheSamePurchaseExactlyOnce() throws Exception {
    var holds = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    var answer = new AtomicReference<String>();
    var status = new java.util.concurrent.atomic.AtomicInteger(200);
    holds.createContext("/", exchange -> {
      byte[] payload = answer.get().getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(status.get(), payload.length);
      exchange.getResponseBody().write(payload);
      exchange.close();
    });
    holds.start();
    try {
      var tokens = mock(OrganizationServiceToken.class);
      when(tokens.forOrganization(any(), any(), any())).thenReturn("llm-token");
      var verifier = new AccountingHoldVerifier(RestClient.builder(), "http://127.0.0.1:" + holds.getAddress().getPort(),
          tokens, "accounting-service", "accounting.account.read", 2000);
      UUID pool = new MarketPoolProvisioningService(core(jdbc), new JdbcMarketChannel(jdbc, manager(jdbc)))
          .provision(context(), OFFER, PACKAGE, 2).pool();
      var service = service(jdbc, verifier);
      String order = UUID.randomUUID().toString();
      String released = UUID.randomUUID().toString();
      service.reserve(caller(), reservation(order, pool, student, PACKAGE));
      service.reserve(caller(), reservation(released, pool, student, PACKAGE));
      String hold = UUID.randomUUID().toString();
      answer.set(accountingHold(hold, order, student, "PENDING"));
      expect(Code.PAYMENT_HELD, () -> service.credit(caller(), settlement(order, hold)));
      answer.set(accountingHold(hold, order, UUID.randomUUID(), "COMMITTED"));
      expect(Code.PAYMENT_EVIDENCE_MISMATCH, () -> service.credit(caller(), settlement(order, hold)));
      answer.set(accountingHold(hold, UUID.randomUUID().toString(), student, "COMMITTED"));
      expect(Code.PAYMENT_EVIDENCE_MISMATCH, () -> service.credit(caller(), settlement(order, hold)));
      status.set(503);
      answer.set("{\"status\":503}");
      expect(Code.PAYMENT_UNVERIFIABLE, () -> service.credit(caller(), settlement(order, hold)));
      status.set(200);
      answer.set(accountingHold(hold, order, student, "COMMITTED"));
      assertThat(service.credit(caller(), settlement(order, hold)).state()).isEqualTo("DELIVERED");
      assertThat(service.credit(caller(), settlement(order, hold)).state()).isEqualTo("DELIVERED");
      assertThat(allocations()).isEqualTo(1);
      // Without the hold id the adapter resolves the order's single hold before releasing.
      answer.set(accountingHold(UUID.randomUUID().toString(), released, student, "RELEASED"));
      assertThat(service.cancel(caller(), settlement(released, null)).state()).isEqualTo("CANCELLED");
      assertThat(allocations()).isEqualTo(1);
      reconciles();
    } finally {
      holds.stop(0);
    }
  }

  private String accountingHold(String hold, String order, UUID buyer, String state) {
    return "{\"hold_id\":\"" + hold + "\",\"order_id\":\"" + order + "\",\"order_type\":\"DIRECT_PURCHASE\","
        + "\"amount\":250,\"status\":\"" + state + "\",\"expires_at\":\"2026-11-10T12:00:00Z\","
        + "\"organization_id\":\"" + organization + "\",\"student_id\":\"" + buyer + "\",\"course_id\":\"" + course
        + "\",\"offer_id\":\"" + OFFER + "\",\"credits_quantity\":" + PACKAGE + "}";
  }

  // ---------------------------------------------------------------- fixtures

  private MarketCreditChannelService service(JdbcTemplate database, MonetaryDebitVerificationPort verifier) {
    var channel = new JdbcMarketChannel(database, manager(database));
    var evidence = new VerifiedMarketPurchaseEvidence(channel, Optional.ofNullable(verifier));
    var core = new JdbcMarketCapacity(database, manager(database), new ObjectMapper(), Optional.of(evidence));
    return new MarketCreditChannelService(core, channel);
  }

  private UUID provision(String usd) {
    // Pool provisioning stays a human G03 command on the B7 core.
    var core = new JdbcMarketCapacity(jdbc, manager(jdbc), new ObjectMapper(), Optional.empty());
    UUID pool = provisionLegacy(usd);
    core.bindPackage(new MarketCapacityPort.PackageBinding(context(), pool, OFFER, PACKAGE, 1));
    return pool;
  }

  private void seedHistoricalReservation() {
    // Simulates a durable pre-V211 7000-credit reservation, before fixed packages existed.
    new TransactionTemplate(manager(jdbc)).executeWithoutResult(status -> {
      UUID command = UUID.randomUUID();
      UUID order = UUID.randomUUID();
      UUID lot = jdbc.queryForObject("select id from llm.credit_lots where cap_id=?", UUID.class, legacyPool);
      jdbc.update("insert into llm.credit_commands(id,course_cohort_id,organization_id,operation,caller_service,"
          + "idempotency_key,fingerprint,request_id,traceparent,result) values (?,?,?,'legacy-reservation','tpi-market',?,'legacy','r',?,'{}')",
          command, course, organization, command, TRACE);
      jdbc.update("insert into llm.credit_market_orders(id,course_cohort_id,organization_id,cap_id,caller_service,"
          + "order_reference,student_id,amount_usd,acquisition,state,evidence_reference)"
          + " values (?,?,?,?,'tpi-market',?,?,0.07,'DIRECT_PURCHASE','RESERVED','b8:reservation')",
          order, course, organization, legacyPool, legacyOrder, student);
      jdbc.update("insert into llm.credit_postings(command_id,course_cohort_id,lot_id,dimension,delta_usd,reference_type,reference_id)"
          + " values (?,?,?,'RESERVATION',0.07,'MARKET_ORDER',?)", command, course, lot, order);
    });
  }

  @Test
  void migrationFrom209PreservesHistoricalFundsAndOrdersWithoutInventingAPackage() {
    var previous = legacyUpgrade;
    var service = previous.service(previous.jdbc, previous.accounting);
    var caller = previous.caller();
    assertThat(previous.jdbc.queryForObject("select package_credits from llm.credit_market_caps where id=?",
        Long.class, legacyPool)).isNull();
    assertThat(previous.poolReserved(legacyPool)).isEqualByComparingTo("0.07");
    var oldTerms = previous.reservation(legacyOrder, legacyPool, previous.student, 7000);
    assertThat(service.reserve(caller, oldTerms).state()).isEqualTo("RESERVED");
    expect(Code.PACKAGE_NOT_CONFIGURED, () -> service.reserve(caller,
        previous.reservation(UUID.randomUUID().toString(), legacyPool, previous.student, PACKAGE)));
    previous.core(previous.jdbc).bindPackage(previous.binding(legacyPool, PACKAGE));
    assertThat(service.reserve(caller, oldTerms).amountUsd()).isEqualByComparingTo("0.07");
    previous.accounting.commitFor("legacy-committed", legacyOrder, previous.student, OFFER, 7000);
    assertThat(service.credit(caller, previous.settlement(legacyOrder, "legacy-committed")).state()).isEqualTo("DELIVERED");
    assertThat(previous.allocations()).isEqualTo(1);
    previous.reconciles();
  }

  private UUID provisionLegacy(String usd) {
    return core(jdbc).configureCap(new MarketCapacityPort.Cap(context(), OFFER, "DIRECT_PURCHASE", new BigDecimal(usd), 0));
  }

  private JdbcMarketCapacity core(JdbcTemplate database) {
    return new JdbcMarketCapacity(database, manager(database), new ObjectMapper(), Optional.empty());
  }

  private MarketCapacityPort.PackageBinding binding(UUID pool, long credits) {
    return new MarketCapacityPort.PackageBinding(context(), pool, OFFER, credits, 1);
  }

  private UUID teacherSource() {
    return teacherSource("0.10", "0.90");
  }

  private UUID teacherSource(String amount, String otherAllocation) {
    var mapper = new ObjectMapper();
    var funding = new JdbcFundingRequests(jdbc, manager(jdbc), new ProviderCredentialRepository(jdbc, mapper), mapper);
    funding.configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    // The personal key is created in the course's organization.
    var scope = new OrganizationScopeContext();
    ProviderCredentialPort.Credential credential;
    try (var ignored = scope.bindOrganization(organization)) {
      credential = new ProviderCredentialRepository(jdbc, mapper, scope).create(new ProviderCredentialPort.StoredCredential(
          new ProviderCredentialPort.CredentialIdentity(UUID.randomUUID(), "fake", "test-personal"), null, Map.of(),
          new VaultSecret("test/only/not-accessed", 1), "test-mask", actor), actor);
    }
    UUID source = funding.request(new FundingRequestPort.Request(context(), credential.id(), CredentialRevision.of(credential),
        null, new BigDecimal(amount)));
    new JdbcFundingApprovals(jdbc, manager(jdbc), new CourseBudgetRepository(jdbc), new ProviderCredentialRepository(jdbc, mapper),
        mapper).decide(new FundingApprovalPort.Decision(context(), source, true, 1, 1));
    // Exhaust institutional capacity so the pool can only be backed by the teacher source.
    grant(UUID.randomUUID(), otherAllocation);
    return source;
  }

  private void grant(UUID beneficiary, String amount) {
    var repository = new CourseBudgetRepository(jdbc);
    new TransactionTemplate(manager(jdbc)).executeWithoutResult(status -> {
      repository.lockCourse(course);
      repository.appendAllocations("PROFESSOR_ASSIGNMENT", List.of(new NewAllocation(course, beneficiary,
          new BigDecimal(amount), "authorized financial fixture", UUID.randomUUID(),
          new CallerIdentity("test-service", actor, "request", "trace"))));
    });
  }

  private JdbcFundingBacking backing() {
    return new JdbcFundingBacking(jdbc, manager(jdbc), new ProviderCredentialRepository(jdbc, new ObjectMapper()),
        new ObjectMapper());
  }

  private FundingRequestPort.Context context() {
    var scope = new CreditProvenancePort.Scope(organization, course);
    return new FundingRequestPort.Context(new CreditProvenancePort.Checkpoint(scope, "approved-evidence", "request", TRACE),
        actor, UUID.randomUUID());
  }

  private Caller caller() {
    return new Caller("tpi-market", organization, "b8-request", TRACE);
  }

  private Caller foreign() {
    return new Caller("tpi-market", UUID.randomUUID(), "b8-request", TRACE);
  }

  private Reservation reservation(String order, UUID pool, UUID buyer, long credits) {
    return new Reservation(course, order, OFFER, pool, buyer, credits);
  }

  private Settlement settlement(String order, String hold) {
    return new Settlement(course, order, null, hold);
  }

  private static void expect(Code code, ThrowingCallable call) {
    assertThatThrownBy(call).isInstanceOfSatisfying(MarketChannelException.class,
        failure -> assertThat(failure.code()).isEqualTo(code));
  }

  private List<String> race(Supplier<String> first, Supplier<String> second) throws Exception {
    var ready = new CountDownLatch(2);
    var start = new CountDownLatch(1);
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var futures = List.of(first, second).stream().map(action -> executor.submit(() -> {
        ready.countDown();
        assertThat(start.await(20, TimeUnit.SECONDS)).isTrue();
        try {
          return action.get();
        } catch (MarketChannelException rejected) {
          return rejected.code().name();
        }
      })).toList();
      assertThat(ready.await(20, TimeUnit.SECONDS)).isTrue();
      start.countDown();
      return List.of(futures.getFirst().get(30, TimeUnit.SECONDS), futures.getLast().get(30, TimeUnit.SECONDS));
    }
  }

  private void reconciles() {
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)", Boolean.class,
        course, course)).isTrue();
    assertThat(jdbc.queryForObject("select not exists(select 1 from llm.credit_lot_positions where course_cohort_id=?"
        + " and cap_id is not null and (allocated_usd<0 or reserved_usd<0 or reserved_usd>allocated_usd))", Boolean.class,
        course)).isTrue();
  }

  private BigDecimal poolReserved(UUID pool) {
    return jdbc.queryForObject("select coalesce(sum(reserved_usd),0) from llm.credit_lot_positions where cap_id=?",
        BigDecimal.class, pool);
  }

  private long allocations() {
    return jdbc.queryForObject("select count(*) from llm.student_ai_allocation where course_cohort_id=?"
        + " and source='MARKET_PURCHASE'", Long.class, course);
  }

  private long count(String table) {
    return jdbc.queryForObject("select count(*) from llm." + table + " where course_cohort_id=?", Long.class, course);
  }

  private static JdbcTemplate database() {
    return new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
  }

  private static DataSourceTransactionManager manager(JdbcTemplate database) {
    return new DataSourceTransactionManager(database.getDataSource());
  }

  /** Test-only monetary authority. It proves nothing about Accounting. */
  private static final class FakeAccounting implements MonetaryDebitVerificationPort {
    private final Map<String, Verification> holds = new ConcurrentHashMap<>();

    void hold(String hold, String order, UUID buyer) {
      put(Status.HELD, hold, order, buyer);
    }

    void commit(String hold, String order, UUID buyer) {
      put(Status.COMMITTED, hold, order, buyer);
    }

    void release(String hold, String order, UUID buyer) {
      put(Status.RELEASED, hold, order, buyer);
    }

    private void put(Status status, String hold, String order, UUID buyer) {
      put(status, hold, order, buyer, OFFER, PACKAGE);
    }

    void commitFor(String hold, String order, UUID buyer, String offer, long credits) {
      put(Status.COMMITTED, hold, order, buyer, offer, credits);
    }

    private void put(Status status, String hold, String order, UUID buyer, String offer, long credits) {
      holds.put(hold, new Verification(status, null, null, buyer, order, offer, credits, hold));
    }

    @Override
    public Verification verify(Claim claim) {
      if (claim.hold() == null) {
        return holds.values().stream().filter(value -> value.order().equals(claim.order())).findFirst()
            .map(value -> withTenant(value, claim)).orElseGet(Verification::unverifiable);
      }
      return Optional.ofNullable(holds.get(claim.hold())).map(value -> withTenant(value, claim))
          .orElseGet(Verification::unverifiable);
    }

    private static Verification withTenant(Verification value, Claim claim) {
      return new Verification(value.status(), claim.organization(), claim.cohort(), value.student(), value.order(), value.offer(),
          value.credits(), value.hold());
    }
  }

}
