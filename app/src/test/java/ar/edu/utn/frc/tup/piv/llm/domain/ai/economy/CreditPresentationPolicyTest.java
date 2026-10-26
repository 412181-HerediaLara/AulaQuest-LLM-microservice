package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionAmountException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** La representación no crea ni redondea cargos monetarios. */
class CreditPresentationPolicyTest {
  @ParameterizedTest
  @CsvSource({"1.00,100000,100000.000", "0.50,50000,50000.000", "0.05,5000,5000.000", "0.001,100,100.000",
      "0.00000001,0,0.001", "-0.00000100,0,-0.100"})
  void officialExamplesAreExact(String usd, String whole, String exact) {
    var result = CreditPresentationPolicy.convert(new BigDecimal(usd), RoundingMode.DOWN);
    assertThat(result.credits()).isEqualTo(whole);
    assertThat(result.exactCredits()).isEqualTo(exact);
  }

  @Test
  void negativeAvailabilityIsNotTruncatedToZeroAndDebtIsVisible() {
    assertThat(CreditPresentationPolicy.convert(new BigDecimal("-0.00000100"), RoundingMode.FLOOR).credits()).isEqualTo("-1");
    assertThat(CreditPresentationPolicy.convert(new BigDecimal("0.00000100"), RoundingMode.CEILING).credits()).isEqualTo("1");
    assertThat(CreditPresentationPolicy.direction(new BigDecimal("-0.00000001"))).isEqualTo("DEBIT");
    assertThat(CreditPresentationPolicy.direction(BigDecimal.ZERO)).isEqualTo("NONE");
    assertThat(CreditPresentationPolicy.direction(BigDecimal.ONE)).isEqualTo("CREDIT");
    assertThat(CreditPresentationPolicy.direction(null)).isEqualTo("NOT_POSTED");
  }

  @Test
  void aggregateBeforeRoundingAndNeverOverflowOrUseFloatingPoint() {
    var small = new BigDecimal("0.00000400");
    assertThat(CreditPresentationPolicy.convert(small, RoundingMode.DOWN).credits()).isEqualTo("0");
    assertThat(CreditPresentationPolicy.convert(small.multiply(new BigDecimal("3")), RoundingMode.DOWN).credits()).isEqualTo("1");
    assertThat(CreditPresentationPolicy.convert(new BigDecimal("9999999999999999.99999999"), RoundingMode.DOWN).exactCredits())
        .isEqualTo("999999999999999999999.999");
    assertThat(CreditPresentationPolicy.convert(null, RoundingMode.DOWN)).isNull();
    assertThatThrownBy(() -> CreditPresentationPolicy.convert(new BigDecimal("0.000000001"), RoundingMode.DOWN))
        .isInstanceOf(ArithmeticException.class);
  }

  @ParameterizedTest
  @CsvSource({"10,0.0001", "100,0.0010", "5000,0.0500", "50000,0.5000", "9999999999990,99999999.9999"})
  void inboundWholeCreditsMapExactlyToCanonicalMoney(String credits, String usd) {
    assertThat(CreditPresentationPolicy.usdForWholeCredits(credits)).isEqualTo(usd);
  }

  @Test
  void inboundWritesRejectFractionalNegativeUnrepresentableAndOversizedCredits() {
    for (String invalid : new String[] {null, "", "0", "-10", "1.5", "01", "1", "11", "9999999999991",
        "10000000000000"}) {
      assertThatThrownBy(() -> CreditPresentationPolicy.usdForWholeCredits(invalid))
          .isInstanceOf(InvalidConsumptionAmountException.class);
    }
  }

  @ParameterizedTest
  @CsvSource({"0.00000001,10", "0.00010000,10", "0.00015000,20", "0.00020000,20"})
  void writeMinimumRoundsUpToAnAcceptedQuantum(String minimumUsd, String credits) {
    assertThat(CreditPresentationPolicy.minimumWriteCredits(new BigDecimal(minimumUsd))).isEqualTo(credits);
    assertThat(CreditPresentationPolicy.usdForWholeCredits(credits)).isNotNull();
  }

  @Test
  void oversizedWholeCreditsReportTheMaximumInsteadOfAFormatError() {
    assertThatThrownBy(() -> CreditPresentationPolicy.usdForWholeCredits("10000000000000"))
        .isInstanceOf(InvalidConsumptionAmountException.class)
        .hasMessageContaining("máximo")
        .hasMessageContaining("13 dígitos");
  }

  @ParameterizedTest
  @CsvSource({"0.39995000,39990", "0.40000000,40000", "0.00009999,0", "-0.00010000,0"})
  void writeMaximumRoundsDownToAnAcceptedQuantum(String availableUsd, String credits) {
    assertThat(CreditPresentationPolicy.maximumWriteCredits(new BigDecimal(availableUsd))).isEqualTo(credits);
  }
}
