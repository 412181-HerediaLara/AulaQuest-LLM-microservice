package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.market.VerifiedMarketPurchaseEvidence;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseBudgetRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcFundingApprovals;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcFundingBacking;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcFundingRequests;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcMarketCapacity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.JdbcMarketChannel;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.NewAllocation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort;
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
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketPoolReplenishmentService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialRevision;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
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

/** B8 replenishment over the real B7 core and PostgreSQL: the same offer keeps
 * the same pool and receives new, backed packages; nothing is counted twice,
 * no order loses its rights and a rejection leaves no trace. Accounting is a
 * test fake, so nothing here proves a real payment or an E2E flow.
 *
 * <p>CREDITS_V1: 100.000 credits = 1 USD. The cohort starts with 1.000.000
 * credits (10 USD) and the offer sells packages of 20.000 credits (0.20 USD). */
class CreditMarketReplenishmentIT {
  private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
      DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
  private static final String TRACE = "00-11111111111111111111111111111111-1111111111111111-01";
  private static final String OFFER = "1234";
  private static final long PACKAGE = 20_000;
  private static final String MARKET = "market-service";
  private JdbcTemplate jdbc;
  private UUID course;
  private UUID organization;
  private UUID teacher;
  private FakeAccounting accounting;

  @BeforeAll
  static void migrate() {
    POSTGRES.start();
    Flyway.configure()
        .placeholders(Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001"))
        .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
        .schemas("llm").defaultSchema("llm").load().migrate();
  }

  @AfterAll
  static void stop() {
    POSTGRES.stop();
  }

  @BeforeEach
  void seed() {
    jdbc = database();
    organization = UUID.randomUUID();
    teacher = UUID.randomUUID();
    accounting = new FakeAccounting();
    course = managedCohort(organization, "10");
  }

  // ---------------------------------------------------------------- required business cases

  @Test
  void anExhaustedPoolReceivesTenMorePackagesOnTheSamePoolAndOfferWithoutTouchingHistory() {
    var provisioned = teacherPools().provision(context(), OFFER, PACKAGE, 10);
    UUID pool = provisioned.pool();
    assertThat(courseFree()).isEqualByComparingTo("8");
    var orders = new ArrayList<String>();
    for (int i = 0; i < 10; i++) {
      orders.add(deliver(pool));
    }
    var exhausted = market().pool(caller(), course, pool);
    assertThat(exhausted.state()).isEqualTo("OPEN");
    assertThat(exhausted.amounts().availableUsd()).isZero();
    assertThat(exhausted.amounts().allocatedUsd()).isZero();
    assertThat(exhausted.amounts().deliveredUsd()).isEqualByComparingTo("2");
    assertThat(packagesAvailable(pool)).isZero();
    // Deliveries moved the allocation to the students: the cohort's free capacity did not change.
    assertThat(courseFree()).isEqualByComparingTo("8");
    // Mercado could show more stock, but without backing a new order is a durable rejection.
    assertThat(market().reserve(caller(), reservation(UUID.randomUUID().toString(), pool)).state()).isEqualTo("REJECTED");

    var done = replenisher().replenish(request(context(), pool, 10, exhausted.version()));

    assertThat(done.result().cap()).isEqualTo(pool);
    assertThat(done.result().resultingVersion()).isEqualTo(exhausted.version() + 1);
    assertThat(done.result().addedUsd()).isEqualByComparingTo("2");
    assertThat(done.pool().snapshot().amounts().availableUsd()).isEqualByComparingTo("2");
    assertThat(done.pool().snapshot().amounts().deliveredUsd()).isEqualByComparingTo("2");
    assertThat(packagesAvailable(pool)).isEqualTo(10);
    assertThat(courseFree()).isEqualByComparingTo("6");
    assertThat(count("credit_market_caps")).isEqualTo(1);
    assertThat(jdbc.queryForObject("select offer_reference from llm.credit_market_caps where id=?", String.class, pool))
        .isEqualTo(OFFER);
    for (String order : orders) {
      assertThat(market().order(caller(), course, order).state()).isEqualTo("DELIVERED");
    }
    assertThat(allocations()).isEqualTo(10);
    for (int i = 0; i < 10; i++) {
      deliver(pool);
    }
    assertThat(packagesAvailable(pool)).isZero();
    assertThat(market().pool(caller(), course, pool).amounts().deliveredUsd()).isEqualByComparingTo("4");
    assertThat(allocations()).isEqualTo(20);
    reconciles();
  }

  @Test
  void twentyPackagesCommitFourHundredThousandCreditsMoreAndTheCohortFreeCapacityDropsExactly() {
    UUID pool = teacherPools().provision(context(), OFFER, PACKAGE, 10).pool();
    long version = version(pool);
    var done = replenisher().replenish(request(context(), pool, 20, version));
    assertThat(done.result().addedUsd()).isEqualByComparingTo("4");
    assertThat(done.pool().snapshot().amounts().allocatedUsd()).isEqualByComparingTo("6");
    assertThat(packagesAvailable(pool)).isEqualTo(30);
    assertThat(courseFree()).isEqualByComparingTo("4");
    reconciles();
  }

  @Test
  void insufficientCohortCapacityIsRejectedWithoutAnyPartialCommitmentOrTrace() {
    UUID pool = teacherPools().provision(context(), OFFER, PACKAGE, 45).pool();
    assertThat(courseFree()).isEqualByComparingTo("1");
    long version = version(pool);
    long lots = lots(pool);
    expect(Code.INSUFFICIENT_COHORT_CAPACITY, () -> replenisher().replenish(request(context(), pool, 10, version)));
    assertThat(version(pool)).isEqualTo(version);
    assertThat(lots(pool)).isEqualTo(lots);
    assertThat(packagesAvailable(pool)).isEqualTo(45);
    assertThat(courseFree()).isEqualByComparingTo("1");
    assertThat(replenishCommands()).isZero();
    // Exactly the free capacity still fits.
    replenisher().replenish(request(context(), pool, 5, version));
    assertThat(courseFree()).isZero();
    assertThat(packagesAvailable(pool)).isEqualTo(50);
    reconciles();
  }

  @Test
  void pendingAndFrozenContributionsNeverBackAReplenishmentUntilReactivated() {
    UUID pool = teacherPools().provision(context(), OFFER, PACKAGE, 1).pool();
    grant(UUID.randomUUID(), "9.80");
    assertThat(courseFree()).isZero();
    var credential = credential();
    UUID source = requestContribution(credential, "0.40");
    // A PENDING teacher contribution is not capacity at all.
    expect(Code.INSUFFICIENT_COHORT_CAPACITY, () -> replenisher().replenish(request(context(), pool, 1, version(pool))));
    approvals().decide(new FundingApprovalPort.Decision(context(), source, true, 1, 1));
    backing().change(new FundingBackingPort.Change(context(), source, "FROZEN", null, 2, 2));
    // Approved but frozen: it exists, but cannot back a sale until reactivated.
    expect(Code.COHORT_CAPACITY_RESTRICTED, () -> replenisher().replenish(request(context(), pool, 1, version(pool))));
    assertThat(replenishCommands()).isZero();
    backing().change(new FundingBackingPort.Change(context(), source, "ACTIVE", credential.id(), 3, 2));
    replenisher().replenish(request(context(), pool, 2, version(pool)));
    assertThat(packagesAvailable(pool)).isEqualTo(3);
    assertThat(jdbc.queryForObject("select count(*) from llm.credit_lots where cap_id=? and source_id=?", Long.class,
        pool, source)).isPositive();
    reconciles();
  }

  @Test
  void aContributionUnderReviewNeverBacksAReplenishment() {
    UUID pool = teacherPools().provision(context(), OFFER, PACKAGE, 1).pool();
    grant(UUID.randomUUID(), "9.80");
    var credential = credential();
    UUID source = requestContribution(credential, "0.40");
    approvals().decide(new FundingApprovalPort.Decision(context(), source, true, 1, 1));
    // A change of the personal key puts its approved contributions under review (V204 trigger).
    jdbc.update("update llm.provider_credentials set public_configuration='{\"rotation\":\"test\"}'::jsonb where id=?",
        credential.id());
    assertThat(jdbc.queryForObject("select backing from llm.credit_funding_sources where id=?", String.class, source))
        .isEqualTo("REVIEW_REQUIRED");
    long version = version(pool);
    expect(Code.COHORT_CAPACITY_RESTRICTED, () -> replenisher().replenish(request(context(), pool, 1, version)));
    assertThat(version(pool)).isEqualTo(version);
    assertThat(replenishCommands()).isZero();
    reconciles();
  }

  // ---------------------------------------------------------------- idempotency and versions

  @Test
  void theSameIdentityAndTermsReplayOnceAndOtherTermsConflictWithoutEffects() {
    UUID pool = teacherPools().provision(context(), OFFER, PACKAGE, 10).pool();
    long version = version(pool);
    var intent = context();
    var first = replenisher().replenish(request(intent, pool, 10, version));
    var replay = replenisher().replenish(request(intent, pool, 10, version));
    assertThat(replay.result().command()).isEqualTo(first.result().command());
    assertThat(replay.result().resultingVersion()).isEqualTo(version + 1);
    assertThat(packagesAvailable(pool)).isEqualTo(20);
    assertThat(courseFree()).isEqualByComparingTo("6");
    expect(Code.IDEMPOTENCY_CONFLICT, () -> replenisher().replenish(request(intent, pool, 11, version)));
    assertThat(replenishCommands()).isEqualTo(1);
    // A lost response is recovered even after the pool moved on.
    replenisher().replenish(request(context(), pool, 1, version + 1));
    assertThat(replenisher().replenish(request(intent, pool, 10, version)).result().command())
        .isEqualTo(first.result().command());
    assertThat(packagesAvailable(pool)).isEqualTo(21);
    reconciles();
  }

  @Test
  void aStaleVersionIsRejectedButDeliveriesNeverChangeThePoolVersion() {
    UUID pool = teacherPools().provision(context(), OFFER, PACKAGE, 2).pool();
    long read = version(pool);
    deliver(pool);
    deliver(pool);
    assertThat(version(pool)).isEqualTo(read);
    replenisher().replenish(request(context(), pool, 1, read));
    expect(Code.CAPACITY_POOL_VERSION_CONFLICT, () -> replenisher().replenish(request(context(), pool, 1, read)));
    assertThat(packagesAvailable(pool)).isEqualTo(1);
    reconciles();
  }

  @Test
  void mercadoRelaysTheTeacherUnderItsOwnNamespaceAndTheJournalRecordsWhoDecided() {
    UUID pool = teacherPools().provision(context(), OFFER, PACKAGE, 1).pool();
    var intent = context();
    replenisher().replenish(request(intent, pool, 1, version(pool)));
    var relayed = new MarketPoolReplenishmentService.Request(intent, MARKET, pool, OFFER, PACKAGE, 1, version(pool));
    replenisher().replenish(relayed);
    var rows = jdbc.queryForList("select caller_service,actor_user_id,idempotency_key from llm.credit_commands"
        + " where operation='market.cap.replenish' and course_cohort_id=? order by created_at", course);
    assertThat(rows).hasSize(2);
    assertThat(rows.getFirst().get("caller_service")).isEqualTo("llm-service");
    assertThat(rows.getLast().get("caller_service")).isEqualTo(MARKET);
    assertThat(rows.getLast().get("actor_user_id")).isEqualTo(teacher);
    assertThat(rows.getLast().get("idempotency_key")).isEqualTo(intent.key());
    assertThat(packagesAvailable(pool)).isEqualTo(3);
    expect(Code.PACKAGE_MISMATCH, () -> replenisher().replenish(new MarketPoolReplenishmentService.Request(context(), MARKET,
        pool, OFFER, PACKAGE * 2, 1, version(pool))));
    // Mercado's identity is (service, replenishment_id): naming another teacher never replenishes twice.
    var otherTeacher = new FundingRequestPort.Context(intent.checkpoint(), UUID.randomUUID(), intent.key());
    long before = version(pool);
    expect(Code.IDEMPOTENCY_CONFLICT, () -> replenisher().replenish(new MarketPoolReplenishmentService.Request(otherTeacher,
        MARKET, pool, OFFER, PACKAGE, 1, relayed.expectedVersion())));
    assertThat(version(pool)).isEqualTo(before);
    assertThat(packagesAvailable(pool)).isEqualTo(3);
    assertThat(replenishCommands()).isEqualTo(2);
    reconciles();
  }

  // ---------------------------------------------------------------- concurrency

  @Test
  void twoDifferentReplenishmentsCompetingForTheLastFreeCapacityHaveOneWinner() throws Exception {
    UUID pool = teacherPools().provision(context(), OFFER, PACKAGE, 45).pool();
    long version = version(pool);
    var first = replenisher(jdbc);
    var second = replenisher(database());
    var outcomes = race(() -> outcome(() -> first.replenish(request(context(), pool, 5, version))),
        () -> outcome(() -> second.replenish(request(context(), pool, 5, version))));
    assertThat(outcomes).containsOnlyOnce("OK");
    assertThat(outcomes).containsAnyOf(Code.CAPACITY_POOL_VERSION_CONFLICT.name(), Code.INSUFFICIENT_COHORT_CAPACITY.name());
    assertThat(courseFree()).isZero();
    assertThat(packagesAvailable(pool)).isEqualTo(50);
    assertThat(replenishCommands()).isEqualTo(1);
    reconciles();
  }

  @Test
  void aReplenishmentRacingAPurchaseKeepsBothAndCountsNothingTwice() throws Exception {
    UUID pool = teacherPools().provision(context(), OFFER, PACKAGE, 1).pool();
    long version = version(pool);
    String order = UUID.randomUUID().toString();
    var buying = market(database());
    var replenishing = replenisher(jdbc);
    var outcomes = race(() -> buying.reserve(caller(), reservation(order, pool)).state(),
        () -> outcome(() -> replenishing.replenish(request(context(), pool, 3, version))));
    assertThat(outcomes).containsExactly("RESERVED", "OK");
    var after = market().pool(caller(), course, pool);
    assertThat(after.amounts().allocatedUsd()).isEqualByComparingTo("0.80");
    assertThat(after.amounts().reservedUsd()).isEqualByComparingTo("0.20");
    assertThat(after.amounts().availableUsd()).isEqualByComparingTo("0.60");
    assertThat(courseFree()).isEqualByComparingTo("9.20");
    reconciles();
  }

  @Test
  void aReplenishmentRacingADeliveryKeepsTheDeliveredHistoryAndTheNewCapacity() throws Exception {
    UUID pool = teacherPools().provision(context(), OFFER, PACKAGE, 1).pool();
    String order = UUID.randomUUID().toString();
    UUID buyer = UUID.randomUUID();
    market().reserve(caller(), new Reservation(course, order, OFFER, pool, buyer, PACKAGE));
    accounting.commit("hold-race", order, buyer);
    long version = version(pool);
    var delivering = market(database());
    var replenishing = replenisher(jdbc);
    var outcomes = race(() -> delivering.credit(caller(), new Settlement(course, order, null, "hold-race")).state(),
        () -> outcome(() -> replenishing.replenish(request(context(), pool, 2, version))));
    assertThat(outcomes).containsExactly("DELIVERED", "OK");
    var after = market().pool(caller(), course, pool);
    assertThat(after.amounts().deliveredUsd()).isEqualByComparingTo("0.20");
    assertThat(after.amounts().allocatedUsd()).isEqualByComparingTo("0.40");
    assertThat(after.amounts().availableUsd()).isEqualByComparingTo("0.40");
    assertThat(allocations()).isEqualTo(1);
    reconciles();
  }

  @Test
  void aReplenishmentRacingAClosureNeverReopensThePoolNorStrandsCapacity() throws Exception {
    UUID pool = teacherPools().provision(context(), OFFER, PACKAGE, 2).pool();
    long version = version(pool);
    var closing = market(database());
    var replenishing = replenisher(jdbc);
    var outcomes = race(() -> closing.close(caller(), course, pool).state(),
        () -> outcome(() -> replenishing.replenish(request(context(), pool, 3, version))));
    var after = market().pool(caller(), course, pool);
    if ("OK".equals(outcomes.getLast())) {
      // Replenished first: the closure then released all free capacity, the added included.
      assertThat(market().close(caller(), course, pool).state()).isEqualTo("CLOSED");
    } else {
      assertThat(outcomes.getLast()).isIn(Code.CAPACITY_POOL_CLOSED.name(), Code.CAPACITY_POOL_VERSION_CONFLICT.name());
      assertThat(replenishCommands()).isZero();
    }
    assertThat(after.state()).isNotEqualTo("OPEN");
    assertThat(market().pool(caller(), course, pool).amounts().allocatedUsd()).isZero();
    assertThat(courseFree()).isEqualByComparingTo("10");
    expect(Code.CAPACITY_POOL_CLOSED, () -> replenisher().replenish(request(context(), pool, 1, version(pool))));
    reconciles();
  }

  // ---------------------------------------------------------------- lifecycle, identity and isolation

  @Test
  void closingAndClosedPoolsAreNeverReplenishedAndAReservedOrderKeepsItsRight() {
    UUID pool = teacherPools().provision(context(), OFFER, PACKAGE, 2).pool();
    String order = UUID.randomUUID().toString();
    UUID buyer = UUID.randomUUID();
    market().reserve(caller(), new Reservation(course, order, OFFER, pool, buyer, PACKAGE));
    replenisher().replenish(request(context(), pool, 1, version(pool)));
    assertThat(market().order(caller(), course, order).state()).isEqualTo("RESERVED");
    assertThat(market().pool(caller(), course, pool).amounts().reservedUsd()).isEqualByComparingTo("0.20");
    assertThat(market().close(caller(), course, pool).state()).isEqualTo("CLOSING");
    expect(Code.CAPACITY_POOL_CLOSED, () -> replenisher().replenish(request(context(), pool, 1, version(pool))));
    accounting.commit("hold-reserved", order, buyer);
    assertThat(market().credit(caller(), new Settlement(course, order, null, "hold-reserved")).state()).isEqualTo("DELIVERED");
    assertThat(market().close(caller(), course, pool).state()).isEqualTo("CLOSED");
    expect(Code.CAPACITY_POOL_CLOSED, () -> replenisher().replenish(request(context(), pool, 1, version(pool))));
    assertThat(replenishCommands()).isEqualTo(1);
    reconciles();
  }

  @Test
  void anotherOfferCohortOrOrganizationCannotReplenishOrSeeThePool() {
    UUID pool = teacherPools().provision(context(), OFFER, PACKAGE, 1).pool();
    long version = version(pool);
    expect(Code.OFFER_MISMATCH, () -> replenisher().replenish(new MarketPoolReplenishmentService.Request(context(),
        "llm-service", pool, "5678", null, 1, version)));
    UUID sibling = managedCohort(organization, "10");
    var siblingContext = context(new CreditProvenancePort.Scope(organization, sibling));
    expect(Code.CAPACITY_POOL_NOT_FOUND, () -> replenisher().replenish(request(siblingContext, pool, 1, version)));
    var foreignContext = context(new CreditProvenancePort.Scope(UUID.randomUUID(), course));
    expect(Code.CONTEXT_NOT_FOUND, () -> replenisher().replenish(request(foreignContext, pool, 1, version)));
    assertThat(replenisher().pools(new CreditProvenancePort.Scope(organization, sibling), 50, 0).items()).isEmpty();
    assertThat(replenisher().pools(new CreditProvenancePort.Scope(UUID.randomUUID(), course), 50, 0).total()).isZero();
    expect(Code.CAPACITY_POOL_NOT_FOUND, () -> replenisher().pool(new CreditProvenancePort.Scope(organization, sibling), pool));
    assertThat(version(pool)).isEqualTo(version);
    assertThat(replenishCommands()).isZero();
    reconciles();
  }

  @Test
  void teacherReadsReportTheSamePositionsAsTheMercadoReadAndPage() {
    UUID first = teacherPools().provision(context(), OFFER, PACKAGE, 3).pool();
    UUID second = teacherPools().provision(context(), "5678", PACKAGE, 2).pool();
    String order = UUID.randomUUID().toString();
    market().reserve(caller(), reservation(order, first));
    deliver(first);
    market().close(caller(), course, second);
    var scope = new CreditProvenancePort.Scope(organization, course);
    var page = replenisher().pools(scope, 1, 0);
    assertThat(page.total()).isEqualTo(2);
    assertThat(page.items()).hasSize(1);
    // Open pools first.
    assertThat(page.items().getFirst().snapshot().cap()).isEqualTo(first);
    assertThat(replenisher().pools(scope, 1, 1).items().getFirst().snapshot().cap()).isEqualTo(second);
    for (UUID pool : List.of(first, second)) {
      var teacherView = replenisher().pool(scope, pool);
      var mercadoView = market().pool(caller(), course, pool);
      var expected = new MarketCapacityPort.CapSnapshot(mercadoView.pool(), mercadoView.state(), mercadoView.version(),
          mercadoView.amounts());
      assertThat(teacherView.snapshot()).usingRecursiveComparison().isEqualTo(expected);
      assertThat(teacherView.packageCredits()).isEqualTo(PACKAGE);
    }
    var detail = replenisher().pool(scope, first).snapshot().amounts();
    assertThat(detail.allocatedUsd()).isEqualByComparingTo("0.40");
    assertThat(detail.reservedUsd()).isEqualByComparingTo("0.20");
    assertThat(detail.availableUsd()).isEqualByComparingTo("0.20");
    assertThat(detail.deliveredUsd()).isEqualByComparingTo("0.20");
    // Allocated = available + reserved + restricted-free; delivered is history, outside allocated.
    assertThat(detail.allocatedUsd()).isEqualByComparingTo(detail.availableUsd().add(detail.reservedUsd()));
    reconciles();
  }

  // ---------------------------------------------------------------- fixtures

  private UUID managedCohort(UUID tenant, String budgetUsd) {
    UUID cohort = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?)", cohort, tenant);
    jdbc.update("insert into llm.course_ai_budget(course_cohort_id,version,total_usd,created_by) values (?,1,?,?)", cohort,
        new BigDecimal(budgetUsd), teacher);
    jdbc.queryForObject("select llm.credit_import_cohort(?,?,?,'checkpoint-test',?)", Object.class, cohort, tenant,
        "approved-test-cut", TRACE);
    jdbc.update("update llm.credit_economy_cohorts set mode='MANAGED',transition_reference='approved-test-frontend'"
        + " where course_cohort_id=?", cohort);
    return cohort;
  }

  private String deliver(UUID pool) {
    String order = UUID.randomUUID().toString();
    UUID buyer = UUID.randomUUID();
    market().reserve(caller(), new Reservation(course, order, OFFER, pool, buyer, PACKAGE));
    String hold = "hold-" + order;
    accounting.commit(hold, order, buyer);
    assertThat(market().credit(caller(), new Settlement(course, order, null, hold)).state()).isEqualTo("DELIVERED");
    return order;
  }

  private MarketPoolReplenishmentService.Request request(FundingRequestPort.Context intent, UUID pool, long packages,
      long version) {
    return new MarketPoolReplenishmentService.Request(intent, "llm-service", pool, OFFER, null, packages, version);
  }

  private FundingRequestPort.Context context() {
    return context(new CreditProvenancePort.Scope(organization, course));
  }

  private FundingRequestPort.Context context(CreditProvenancePort.Scope scope) {
    return new FundingRequestPort.Context(new CreditProvenancePort.Checkpoint(scope, "approved-evidence", "request", TRACE),
        teacher, UUID.randomUUID());
  }

  private Caller caller() {
    return new Caller(MARKET, organization, "b8-request", TRACE);
  }

  private Reservation reservation(String order, UUID pool) {
    return new Reservation(course, order, OFFER, pool, UUID.randomUUID(), PACKAGE);
  }

  private MarketPoolProvisioningService teacherPools() {
    return new MarketPoolProvisioningService(core(jdbc), new JdbcMarketChannel(jdbc, manager(jdbc)));
  }

  private MarketPoolReplenishmentService replenisher() {
    return replenisher(jdbc);
  }

  private MarketPoolReplenishmentService replenisher(JdbcTemplate database) {
    return new MarketPoolReplenishmentService(core(database), new JdbcMarketChannel(database, manager(database)));
  }

  private MarketCreditChannelService market() {
    return market(jdbc);
  }

  private MarketCreditChannelService market(JdbcTemplate database) {
    return new MarketCreditChannelService(core(database), new JdbcMarketChannel(database, manager(database)));
  }

  private JdbcMarketCapacity core(JdbcTemplate database) {
    var channel = new JdbcMarketChannel(database, manager(database));
    var evidence = new VerifiedMarketPurchaseEvidence(channel, Optional.of(accounting));
    return new JdbcMarketCapacity(database, manager(database), new ObjectMapper(), Optional.of(evidence));
  }

  private UUID requestContribution(ProviderCredentialPort.Credential credential, String amount) {
    var funding = funding();
    funding.configureLimit(new FundingRequestPort.LimitChange(context(), "COHORT", course, BigDecimal.ONE, 0));
    return funding.request(new FundingRequestPort.Request(context(), credential.id(), CredentialRevision.of(credential), null,
        new BigDecimal(amount)));
  }

  private JdbcFundingRequests funding() {
    var mapper = new ObjectMapper();
    return new JdbcFundingRequests(jdbc, manager(jdbc), new ProviderCredentialRepository(jdbc, mapper), mapper);
  }

  private JdbcFundingApprovals approvals() {
    var mapper = new ObjectMapper();
    return new JdbcFundingApprovals(jdbc, manager(jdbc), new CourseBudgetRepository(jdbc),
        new ProviderCredentialRepository(jdbc, mapper), mapper);
  }

  private JdbcFundingBacking backing() {
    return new JdbcFundingBacking(jdbc, manager(jdbc), new ProviderCredentialRepository(jdbc, new ObjectMapper()),
        new ObjectMapper());
  }

  private ProviderCredentialPort.Credential credential() {
    var scope = new OrganizationScopeContext();
    try (var ignored = scope.bindOrganization(organization)) {
      return new ProviderCredentialRepository(jdbc, new ObjectMapper(), scope).create(new ProviderCredentialPort.StoredCredential(
          new ProviderCredentialPort.CredentialIdentity(UUID.randomUUID(), "fake", "test-personal"), null, Map.of(),
          new VaultSecret("test/only/not-accessed", 1), "test-mask", teacher), teacher);
    }
  }

  private void grant(UUID beneficiary, String amount) {
    var repository = new CourseBudgetRepository(jdbc);
    new TransactionTemplate(manager(jdbc)).executeWithoutResult(status -> {
      repository.lockCourse(course);
      repository.appendAllocations("PROFESSOR_ASSIGNMENT", List.of(new NewAllocation(course, beneficiary,
          new BigDecimal(amount), "authorized financial fixture", UUID.randomUUID(),
          new CallerIdentity("test-service", teacher, "request", "trace"))));
    });
  }

  private static String outcome(Runnable action) {
    action.run();
    return "OK";
  }

  private long packagesAvailable(UUID pool) {
    String offer = jdbc.queryForObject("select offer_reference from llm.credit_market_caps where id=?", String.class, pool);
    return market().link(caller(), new MarketChannelCommands.PoolLink(course, offer, PACKAGE)).packagesAvailable();
  }

  private long version(UUID pool) {
    return jdbc.queryForObject("select version from llm.credit_market_caps where id=?", Long.class, pool);
  }

  private long lots(UUID pool) {
    return jdbc.queryForObject("select count(*) from llm.credit_lots where cap_id=?", Long.class, pool);
  }

  private BigDecimal courseFree() {
    return jdbc.queryForObject("select greatest(coalesce(sum(case when backing='ACTIVE' and approval='APPROVED'"
        + " then greatest(signed_free_usd,0) else 0 end + least(signed_free_usd,0)),0),0)"
        + " from llm.credit_source_positions where course_cohort_id=?", BigDecimal.class, course);
  }

  private long replenishCommands() {
    return jdbc.queryForObject("select count(*) from llm.credit_commands where operation='market.cap.replenish'"
        + " and course_cohort_id=?", Long.class, course);
  }

  private long allocations() {
    return jdbc.queryForObject("select count(*) from llm.student_ai_allocation where course_cohort_id=?"
        + " and source='MARKET_PURCHASE'", Long.class, course);
  }

  private long count(String table) {
    return jdbc.queryForObject("select count(*) from llm." + table + " where course_cohort_id=?", Long.class, course);
  }

  private void reconciles() {
    assertThat(jdbc.queryForObject("select llm.credit_positions_match(?) and llm.credit_facts_match(?)", Boolean.class,
        course, course)).isTrue();
    assertThat(jdbc.queryForObject("select not exists(select 1 from llm.credit_lot_positions where course_cohort_id=?"
        + " and cap_id is not null and (allocated_usd<0 or reserved_usd<0 or reserved_usd>allocated_usd))", Boolean.class,
        course)).isTrue();
  }

  private static MarketChannelException expect(Code code, ThrowingCallable call) {
    var failure = new MarketChannelException[1];
    assertThatThrownBy(call).isInstanceOfSatisfying(MarketChannelException.class, rejected -> {
      assertThat(rejected.code()).isEqualTo(code);
      failure[0] = rejected;
    });
    return failure[0];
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

  private static JdbcTemplate database() {
    return new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
  }

  private static DataSourceTransactionManager manager(JdbcTemplate database) {
    return new DataSourceTransactionManager(database.getDataSource());
  }

  /** Test-only monetary authority. It proves nothing about Accounting. */
  private static final class FakeAccounting implements MonetaryDebitVerificationPort {
    private final Map<String, Verification> holds = new ConcurrentHashMap<>();

    void commit(String hold, String order, UUID buyer) {
      holds.put(hold, new Verification(Status.COMMITTED, null, null, buyer, order, OFFER, PACKAGE, hold));
    }

    @Override
    public Verification verify(Claim claim) {
      var known = claim.hold() == null
          ? holds.values().stream().filter(value -> value.order().equals(claim.order())).findFirst()
          : Optional.ofNullable(holds.get(claim.hold()));
      return known.map(value -> new Verification(value.status(), claim.organization(), claim.cohort(), value.student(),
          value.order(), value.offer(), value.credits(), value.hold())).orElseGet(Verification::unverifiable);
    }
  }
}
