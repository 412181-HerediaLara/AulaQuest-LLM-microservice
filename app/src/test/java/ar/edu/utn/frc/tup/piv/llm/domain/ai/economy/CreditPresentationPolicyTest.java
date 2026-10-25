package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.math.RoundingMode;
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
}
