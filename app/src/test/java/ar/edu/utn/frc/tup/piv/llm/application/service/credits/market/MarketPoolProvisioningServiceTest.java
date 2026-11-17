package ar.edu.utn.frc.tup.piv.llm.application.service.credits.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class MarketPoolProvisioningServiceTest {
  private static final String TRACE = "00-11111111111111111111111111111111-1111111111111111-01";
  private static final String OFFER = "42";
  private static final long PACKAGE = 5000;
  private final MarketCapacityPort market = mock(MarketCapacityPort.class);
  private final MarketChannelPort channel = mock(MarketChannelPort.class);
  private final MarketPoolProvisioningService service = new MarketPoolProvisioningService(market, channel);
  private final CreditProvenancePort.Scope scope = new CreditProvenancePort.Scope(UUID.randomUUID(), UUID.randomUUID());
  private final FundingRequestPort.Context context = new FundingRequestPort.Context(
      new CreditProvenancePort.Checkpoint(scope, "market-offer:42", "request", TRACE), UUID.randomUUID(), UUID.randomUUID());
  private final UUID pool = UUID.randomUUID();

  @BeforeEach
  void managedCohort() {
    when(channel.managed(scope)).thenReturn(true);
    when(market.inspect(scope, pool)).thenReturn(snapshot(1, "0.30"), snapshot(2, "0.30"));
  }

  @Test
  void provisionsAndBindsTheExactPackageInOneCommand() {
    when(market.provisionCap(any(), org.mockito.ArgumentMatchers.eq(PACKAGE))).thenReturn(pool);
    var view = service.provision(context, OFFER, PACKAGE, 6);
    var cap = ArgumentCaptor.forClass(MarketCapacityPort.Cap.class);
    verify(market).provisionCap(cap.capture(), org.mockito.ArgumentMatchers.eq(PACKAGE));
    assertThat(cap.getValue().amountUsd()).isEqualByComparingTo("0.30");
    assertThat(cap.getValue().context()).isEqualTo(context);
    assertThat(view.pool()).isEqualTo(pool);
    assertThat(view.packagesAvailable()).isEqualTo(6);
  }

  @Test
  void cohortOutsideTheManagedEconomyCannotSellCredits() {
    when(channel.managed(scope)).thenReturn(false);
    assertThatThrownBy(() -> service.provision(context, OFFER, PACKAGE, 6)).isInstanceOf(IllegalStateException.class);
    verifyNoInteractions(market);
  }

  @Test
  void invalidOfferPackageOrCountIsRejectedBeforeAnyCommand() {
    for (String offer : new String[] {null, "", "market-offer:42", "042", "-1", "99999999999999999999"}) {
      assertThatThrownBy(() -> service.provision(context, offer, PACKAGE, 6)).as(offer)
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> service.provision(context, OFFER, 0, 6)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> service.provision(context, OFFER, 5, 6)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> service.provision(context, OFFER, PACKAGE, 0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> service.provision(context, OFFER, PACKAGE, MarketPoolProvisioningService.MAX_PACKAGES + 1))
        .isInstanceOf(IllegalArgumentException.class);
    verifyNoInteractions(market);
  }

  @Test
  void packageMustFitAccountingsSignedIntAndBeAMultipleOfTen() {
    // Not a multiple of 10, beyond Accounting's INT, or not positive: rejected before any command.
    for (long invalid : new long[] {-10, Integer.MAX_VALUE, (long) Integer.MAX_VALUE + 3, Long.MAX_VALUE}) {
      assertThatThrownBy(() -> service.provision(context, OFFER, invalid, 1)).as(Long.toString(invalid))
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> service.provision(context, OFFER, PACKAGE, -1)).isInstanceOf(IllegalArgumentException.class);
    verifyNoInteractions(market);
  }

  @Test
  void largestAccountingPackageAndTheWholePackageStockAreProvisionedExactly() {
    // The largest multiple of 10 that still fits Accounting's signed INT quantity.
    long largest = Integer.MAX_VALUE - 7;
    when(market.provisionCap(any(), org.mockito.ArgumentMatchers.eq(largest))).thenReturn(pool);
    when(market.provisionCap(any(), org.mockito.ArgumentMatchers.eq(PACKAGE))).thenReturn(pool);
    service.provision(context, OFFER, largest, 1);
    service.provision(context, OFFER, PACKAGE, MarketPoolProvisioningService.MAX_PACKAGES);
    var cap = ArgumentCaptor.forClass(MarketCapacityPort.Cap.class);
    verify(market).provisionCap(cap.capture(), org.mockito.ArgumentMatchers.eq(largest));
    assertThat(cap.getValue().amountUsd()).isEqualByComparingTo("21474.8364");
    verify(market).provisionCap(cap.capture(), org.mockito.ArgumentMatchers.eq(PACKAGE));
    assertThat(cap.getValue().amountUsd()).isEqualByComparingTo("5000");
  }

  private static MarketCapacityPort.CapSnapshot snapshot(long version, String available) {
    return new MarketCapacityPort.CapSnapshot(UUID.randomUUID(), "OPEN", version, new MarketCapacityPort.CapAmounts(
        new BigDecimal(available), new BigDecimal(available), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
  }
}
