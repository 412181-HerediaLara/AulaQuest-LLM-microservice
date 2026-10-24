package ar.edu.utn.frc.tup.piv.llm.application.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El saldo cargado de una key: la última corrección y las recargas que siguieron. */
class KeyFundsTest {
  private static final Instant T0 = Instant.parse("2026-10-23T10:00:00Z");

  private static KeyFundsMovement move(FundsMovement kind, String amount, long minutes) {
    return new KeyFundsMovement(kind, new ProviderFundsEntry(UUID.randomUUID(), "groq", new BigDecimal(amount),
        "carga", UUID.randomUUID(), T0.plusSeconds(minutes * 60)));
  }

  @Test
  void aKeyNeverFundedHasNothingAndCountsAllItsConsumption() {
    assertThat(KeyFunds.of(List.of())).isEqualTo(KeyFunds.NONE);
    assertThat(KeyFunds.of(null).since()).isNull();
    assertThat(KeyFunds.NONE.fundedUsd()).isEqualByComparingTo("0");
  }

  @Test
  void aCorrectionResetsTheBalanceAndTheTopUpsAfterItAddUp() {
    var funds = KeyFunds.of(List.of(move(FundsMovement.TOP_UP, "3", 0), move(FundsMovement.SET, "10", 5),
        move(FundsMovement.TOP_UP, "2.5", 10), move(FundsMovement.TOP_UP, "1", 15)));

    assertThat(funds.fundedUsd()).isEqualByComparingTo("13.5");
    assertThat(funds.since()).isEqualTo(T0.plusSeconds(300));
    assertThat(funds.lastMovement().entry().amountUsd()).isEqualByComparingTo("1");
  }

  @Test
  void onlyTopUpsCountFromTheFirstOne() {
    var funds = KeyFunds.of(List.of(move(FundsMovement.TOP_UP, "5", 0), move(FundsMovement.TOP_UP, "5", 30)));

    assertThat(funds.fundedUsd()).isEqualByComparingTo("10");
    assertThat(funds.since()).isEqualTo(T0);
  }

  @Test
  void theLatestCorrectionWins() {
    var funds = KeyFunds.of(List.of(move(FundsMovement.SET, "50", 0), move(FundsMovement.SET, "4", 60)));

    assertThat(funds.fundedUsd()).isEqualByComparingTo("4");
    assertThat(funds.since()).isEqualTo(T0.plusSeconds(3600));
  }
}
