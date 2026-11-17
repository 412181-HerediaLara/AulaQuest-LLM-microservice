package ar.edu.utn.frc.tup.piv.llm.application.service.credits.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException.Code;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The use case validates and classifies before the B7 command; the command
 * itself (locks, capacity, idempotency) is proven on PostgreSQL in
 * {@code CreditMarketReplenishmentIT}. */
class MarketPoolReplenishmentServiceTest {
  private static final String TRACE = "00-11111111111111111111111111111111-1111111111111111-01";
  private static final long PACKAGE = 20_000;
  private final UUID organization = UUID.randomUUID();
  private final UUID cohort = UUID.randomUUID();
  private final UUID pool = UUID.randomUUID();
  private final CreditProvenancePort.Scope scope = new CreditProvenancePort.Scope(organization, cohort);
  private final MarketCapacityPort market = mock(MarketCapacityPort.class);
  private final MarketChannelPort channel = mock(MarketChannelPort.class);
  private final MarketPoolReplenishmentService service = new MarketPoolReplenishmentService(market, channel);

  @BeforeEach
  void openManagedPool() {
    when(channel.managed(scope)).thenReturn(true);
    when(channel.pool(scope, pool)).thenReturn(Optional.of(listing("DIRECT", PACKAGE, 3)));
  }

  @Test
  void tenPackagesOfTwentyThousandCommitExactlyTwoHundredThousandCreditsOnTheSamePool() {
    UUID command = UUID.randomUUID();
    when(market.replenishCap(any())).thenReturn(new MarketCapacityPort.Replenished(command, pool, 4, new BigDecimal("2.0000")));
    var done = service.replenish(request(null, 10, 3));
    var sent = ArgumentCaptor.forClass(MarketCapacityPort.Replenishment.class);
    verify(market).replenishCap(sent.capture());
    assertThat(sent.getValue().cap()).isEqualTo(pool);
    assertThat(sent.getValue().offerReference()).isEqualTo("1234");
    assertThat(sent.getValue().packageCredits()).isEqualTo(PACKAGE);
    assertThat(sent.getValue().additionalPackages()).isEqualTo(10);
    assertThat(sent.getValue().expectedVersion()).isEqualTo(3);
    assertThat(sent.getValue().caller()).isEqualTo("llm-service");
    // 200.000 credits = 2 USD in CREDITS_V1; never rounded.
    assertThat(sent.getValue().amountUsd()).isEqualByComparingTo("2");
    assertThat(done.result().command()).isEqualTo(command);
    assertThat(done.addedPackages()).isEqualTo(10);
    assertThat(done.packageCredits()).isEqualTo(PACKAGE);
    assertThat(done.offer()).isEqualTo("1234");
  }

  @Test
  void twentyPackagesCommitFourHundredThousandCreditsAndAnAssertedPackageMustMatch() {
    when(market.replenishCap(any())).thenReturn(new MarketCapacityPort.Replenished(UUID.randomUUID(), pool, 4,
        new BigDecimal("4.0000")));
    service.replenish(request(PACKAGE, 20, 3));
    var sent = ArgumentCaptor.forClass(MarketCapacityPort.Replenishment.class);
    verify(market).replenishCap(sent.capture());
    assertThat(sent.getValue().amountUsd()).isEqualByComparingTo("4");
    expect(Code.PACKAGE_MISMATCH, () -> service.replenish(request(PACKAGE * 2, 20, 3)));
  }

  @Test
  void zeroNegativeOversizedOrUnversionedIncrementsAreRejectedWithoutTouchingTheCore() {
    expect(Code.INVALID_REQUEST, () -> service.replenish(request(null, 0, 3)));
    expect(Code.INVALID_REQUEST, () -> service.replenish(request(null, -5, 3)));
    expect(Code.INVALID_REQUEST, () -> service.replenish(request(null, MarketCapacityPort.MAX_PACKAGES + 1, 3)));
    expect(Code.INVALID_REQUEST, () -> service.replenish(request(null, 10, 0)));
    expect(Code.INVALID_REQUEST, () -> service.replenish(new MarketPoolReplenishmentService.Request(context(), "llm-service",
        pool, "not-a-mercado-id", null, 10, 3)));
    verify(market, never()).replenishCap(any());
  }

  @Test
  void anAmountBeyondTheMonetaryBoundsIsInvalidInsteadOfOverflowing() {
    // 9.999.999.999.990 credits per package times 100.000 packages exceeds the exact USD range.
    when(channel.pool(scope, pool)).thenReturn(Optional.of(listing("DIRECT", 9_999_999_999_990L, 3)));
    expect(Code.INVALID_REQUEST, () -> service.replenish(request(null, MarketCapacityPort.MAX_PACKAGES, 3)));
    verify(market, never()).replenishCap(any());
  }

  @Test
  void unmanagedCohortForeignAuctionOrLegacyPoolsAreNamedRejections() {
    when(channel.managed(scope)).thenReturn(false);
    expect(Code.CONTEXT_NOT_FOUND, () -> service.replenish(request(null, 10, 3)));
    when(channel.managed(scope)).thenReturn(true);
    when(channel.pool(scope, pool)).thenReturn(Optional.empty());
    expect(Code.CAPACITY_POOL_NOT_FOUND, () -> service.replenish(request(null, 10, 3)));
    when(channel.pool(scope, pool)).thenReturn(Optional.of(listing("AUCTION", PACKAGE, 3)));
    expect(Code.CAPACITY_POOL_NOT_FOUND, () -> service.replenish(request(null, 10, 3)));
    when(channel.pool(scope, pool)).thenReturn(Optional.of(listing("DIRECT", null, 3)));
    expect(Code.PACKAGE_NOT_CONFIGURED, () -> service.replenish(request(null, 10, 3)));
    verify(market, never()).replenishCap(any());
  }

  @Test
  void aReusedKeyWithOtherTermsIsAnIdempotencyConflictAndCoreRejectionsKeepTheirCode() {
    doThrow(new IdempotencyConflictException("other terms", null)).when(market).replenishCap(any());
    expect(Code.IDEMPOTENCY_CONFLICT, () -> service.replenish(request(null, 10, 3)));
    doThrow(new MarketChannelException(Code.INSUFFICIENT_COHORT_CAPACITY)).when(market).replenishCap(any());
    expect(Code.INSUFFICIENT_COHORT_CAPACITY, () -> service.replenish(request(null, 10, 3)));
  }

  @Test
  void theTeacherListPagesWithinBoundsAndTheDetailIsScoped() {
    when(channel.pools(scope, 50, 0)).thenReturn(List.of(listing("DIRECT", PACKAGE, 3)));
    when(channel.poolCount(scope)).thenReturn(1L);
    var page = service.pools(scope, 50, 0);
    assertThat(page.items()).hasSize(1);
    assertThat(page.total()).isEqualTo(1);
    expect(Code.INVALID_REQUEST, () -> service.pools(scope, 0, 0));
    expect(Code.INVALID_REQUEST, () -> service.pools(scope, MarketPoolReplenishmentService.MAX_PAGE + 1, 0));
    expect(Code.INVALID_REQUEST, () -> service.pools(scope, 10, -1));
    assertThat(service.pool(scope, pool).snapshot().cap()).isEqualTo(pool);
    expect(Code.CAPACITY_POOL_NOT_FOUND, () -> service.pool(scope, UUID.randomUUID()));
  }

  private MarketPoolReplenishmentService.Request request(Long asserted, long packages, long version) {
    return new MarketPoolReplenishmentService.Request(context(), "llm-service", pool, "1234", asserted, packages, version);
  }

  private FundingRequestPort.Context context() {
    return new FundingRequestPort.Context(new CreditProvenancePort.Checkpoint(scope, "evidence", "request", TRACE),
        UUID.randomUUID(), UUID.randomUUID());
  }

  private MarketChannelPort.PoolListing listing(String kind, Long packageCredits, long version) {
    var amounts = new MarketCapacityPort.CapAmounts(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
        new BigDecimal("2"));
    return new MarketChannelPort.PoolListing(new MarketCapacityPort.CapSnapshot(pool, "OPEN", version, amounts), "1234", kind,
        packageCredits);
  }

  private static void expect(Code code, ThrowingCallable call) {
    assertThatThrownBy(call).isInstanceOfSatisfying(MarketChannelException.class,
        failure -> assertThat(failure.code()).isEqualTo(code));
  }
}
