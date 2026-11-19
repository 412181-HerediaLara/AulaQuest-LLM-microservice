package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class CreditBalanceSettingsTest {

  @Test
  void withoutValuesTheLedgerRulesAndEveryUseCounts() {
    var settings = new CreditBalanceSettings(null, null);
    assertThat(settings.balanceMode()).isEqualTo(CreditBalanceSettings.BalanceMode.LEDGER);
    assertThat(settings.cosmetic()).isFalse();
    assertThat(settings.usageSince()).isEqualTo(Instant.EPOCH);
  }

  @Test
  void cosmeticCreditsCountUsesFromTheConfiguredCutoff() {
    Instant cutoff = Instant.parse("2026-11-20T09:00:00Z");
    var settings = new CreditBalanceSettings(CreditBalanceSettings.BalanceMode.COSMETIC,
        new CreditBalanceSettings.Cosmetic(cutoff));
    assertThat(settings.cosmetic()).isTrue();
    assertThat(settings.usageSince()).isEqualTo(cutoff);
    assertThat(new CreditBalanceSettings(CreditBalanceSettings.BalanceMode.COSMETIC).usageSince()).isEqualTo(Instant.EPOCH);
  }
}
