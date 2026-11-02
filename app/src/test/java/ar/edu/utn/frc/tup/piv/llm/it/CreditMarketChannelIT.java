package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.market.VerifiedMarketPurchaseEvidence;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.JdbcEconomicLedgerAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcFundingApprovals;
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
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseBudgetRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialRevision;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** B8 channel over the real B7 core and PostgreSQL. Accounting is a test fake:
 * these tests prove LLM-side guarantees, never a real payment or an E2E flow. */
class CreditMarketChannelIT {
  private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
      DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
  private static final String TRACE = "00-11111111111111111111111111111111-1111111111111111-01";
  private static final String OFFER = "mercado-offer-ia-5000";
  private static final long PACKAGE = 5000;
  private JdbcTemplate jdbc;
  private UUID course;
  private UUID organization;
  private UUID student;
  private UUID actor;
  private FakeAccounting accounting;

  @BeforeAll
  static void migrate() {
    POSTGRES.start();
    Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
        .schemas("llm").defaultSchema("llm").load().migrate();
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
    // Approved-transition fixture only: no production activation command exists.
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
        new Reservation(course, UUID.randomUUID().toString(), "another-offer", pool, student, PACKAGE)));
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
    return core.configureCap(new MarketCapacityPort.Cap(context(), OFFER, "DIRECT_PURCHASE", new BigDecimal(usd), 0));
  }

  private UUID teacherSource() {
    var mapper = new ObjectMapper();
    var funding = new JdbcFundingRequests(jdbc, manager(jdbc), new ProviderCredentialRepository(jdbc, mapper), mapper);
    funding.configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    var credential = new ProviderCredentialRepository(jdbc, mapper).create(new ProviderCredentialPort.StoredCredential(
        new ProviderCredentialPort.CredentialIdentity(UUID.randomUUID(), "fake", "test-personal"), null, Map.of(),
        new VaultSecret("test/only/not-accessed", 1), "test-mask", actor), actor);
    UUID source = funding.request(new FundingRequestPort.Request(context(), credential.id(), CredentialRevision.of(credential),
        null, new BigDecimal("0.10")));
    new JdbcFundingApprovals(jdbc, manager(jdbc), new CourseBudgetRepository(jdbc), new ProviderCredentialRepository(jdbc, mapper),
        mapper).decide(new FundingApprovalPort.Decision(context(), source, true, 1, 1));
    // Exhaust institutional capacity so the pool can only be backed by the teacher source.
    var repository = new CourseBudgetRepository(jdbc);
    new TransactionTemplate(manager(jdbc)).executeWithoutResult(status -> {
      repository.lockCourse(course);
      repository.appendAllocations("PROFESSOR_ASSIGNMENT", List.of(new NewAllocation(course, UUID.randomUUID(),
          new BigDecimal("0.90"), "authorized financial fixture", UUID.randomUUID(),
          new CallerIdentity("test-service", actor, "request", "trace"))));
    });
    return source;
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
      holds.put(hold, new Verification(status, null, buyer, order, offer, credits, hold));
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
      return new Verification(value.status(), claim.organization(), value.student(), value.order(), value.offer(),
          value.credits(), value.hold());
    }
  }

}
