package ar.edu.utn.frc.tup.piv.llm.application.service.credits.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort;
import java.math.BigDecimal;
import java.util.Optional;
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
  void newOfferGetsAPoolOfTheRequestedPackagesAndItsFixedPackage() {
    when(channel.directPool(scope, OFFER)).thenReturn(Optional.empty());
    when(market.configureCap(any())).thenReturn(pool);
    when(channel.packageCredits(scope, pool)).thenReturn(Optional.empty());
    var view = service.provision(context, OFFER, PACKAGE, 6);
    var cap = ArgumentCaptor.forClass(MarketCapacityPort.Cap.class);
    verify(market).configureCap(cap.capture());
    assertThat(cap.getValue().amountUsd()).isEqualByComparingTo("0.30");
    assertThat(cap.getValue().acquisition()).isEqualTo("DIRECT_PURCHASE");
    assertThat(cap.getValue().offerReference()).isEqualTo(OFFER);
    assertThat(cap.getValue().expectedVersion()).isZero();
    var binding = ArgumentCaptor.forClass(MarketCapacityPort.PackageBinding.class);
    verify(market).bindPackage(binding.capture());
    assertThat(binding.getValue().packageCredits()).isEqualTo(PACKAGE);
    assertThat(binding.getValue().expectedVersion()).isEqualTo(1);
    assertThat(binding.getValue().context().key()).isNotEqualTo(context.key());
    assertThat(view.pool()).isEqualTo(pool);
    assertThat(view.packageCredits()).isEqualTo(PACKAGE);
    assertThat(view.packagesAvailable()).isEqualTo(6);
  }

  @Test
  void retryWithTheSameKeyDerivesTheSamePackageCommand() {
    when(channel.directPool(scope, OFFER)).thenReturn(Optional.of(pool));
    when(channel.packageCredits(scope, pool)).thenReturn(Optional.empty());
    service.provision(context, OFFER, PACKAGE, 6);
    when(market.inspect(scope, pool)).thenReturn(snapshot(1, "0.30"));
    service.provision(context, OFFER, PACKAGE, 6);
    var binding = ArgumentCaptor.forClass(MarketCapacityPort.PackageBinding.class);
    verify(market, org.mockito.Mockito.times(2)).bindPackage(binding.capture());
    assertThat(binding.getAllValues().getFirst().context().key()).isEqualTo(binding.getAllValues().getLast().context().key());
    verify(market, never()).configureCap(any());
  }

  @Test
  void provisionedOfferIsReturnedAsIsAndAnotherPackageIsAConflict() {
    when(channel.directPool(scope, OFFER)).thenReturn(Optional.of(pool));
    when(channel.packageCredits(scope, pool)).thenReturn(Optional.of(PACKAGE));
    assertThat(service.provision(context, OFFER, PACKAGE, 99).pool()).isEqualTo(pool);
    verify(market, never()).configureCap(any());
    verify(market, never()).bindPackage(any());
    assertThatThrownBy(() -> service.provision(context, OFFER, 1000, 6)).isInstanceOf(IllegalStateException.class);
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

  private static MarketCapacityPort.CapSnapshot snapshot(long version, String available) {
    return new MarketCapacityPort.CapSnapshot(UUID.randomUUID(), "OPEN", version, new MarketCapacityPort.CapAmounts(
        new BigDecimal(available), new BigDecimal(available), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
  }
}
