package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class FundsAmountTest {

  @Test
  void aValidAmountKeepsFourDecimals() {
    assertThat(FundsAmount.parse("20").toPlainString()).isEqualTo("20.0000");
    assertThat(FundsAmount.parse(" 0.0001 ").toPlainString()).isEqualTo("0.0001");
    assertThat(FundsAmount.parse("12.50").toPlainString()).isEqualTo("12.5000");
    assertThat(FundsAmount.parse("0").toPlainString()).isEqualTo("0.0000");
  }

  @Test
  void trailingZerosBeyondFourDecimalsAreAccepted() {
    assertThat(FundsAmount.parse("1.50000").toPlainString()).isEqualTo("1.5000");
  }

  @Test
  void eightIntegerDigitsAreTheLimit() {
    assertThat(FundsAmount.parse("99999999.9999").toPlainString()).isEqualTo("99999999.9999");
    assertThatThrownBy(() -> FundsAmount.parse("100000000"))
        .isInstanceOf(InvalidConsumptionAmountException.class)
        .hasMessageContaining("demasiado grande");
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"   "})
  void aMissingAmountIsRejected(String text) {
    assertThatThrownBy(() -> FundsAmount.parse(text))
        .isInstanceOf(InvalidConsumptionAmountException.class)
        .hasMessageContaining("obligatorio");
  }

  @ParameterizedTest
  @ValueSource(strings = {"abc", "1,5", "$20", "NaN"})
  void textThatIsNotADecimalIsRejected(String text) {
    assertThatThrownBy(() -> FundsAmount.parse(text))
        .isInstanceOf(InvalidConsumptionAmountException.class)
        .hasMessageContaining("cadena decimal");
  }

  @Test
  void aNegativeAmountIsRejected() {
    assertThatThrownBy(() -> FundsAmount.parse("-0.0001"))
        .isInstanceOf(InvalidConsumptionAmountException.class)
        .hasMessageContaining("negativo");
  }

  @Test
  void moreThanFourSignificantDecimalsAreRejected() {
    assertThatThrownBy(() -> FundsAmount.parse("1.00001"))
        .isInstanceOf(InvalidConsumptionAmountException.class)
        .hasMessageContaining("4 decimales");
  }

  @Test
  void scientificNotationIsReadAsItsExactValue() {
    assertThat(FundsAmount.parse("1E+3").toPlainString()).isEqualTo("1000.0000");
    assertThatThrownBy(() -> FundsAmount.parse("1E-5"))
        .isInstanceOf(InvalidConsumptionAmountException.class);
  }
}
