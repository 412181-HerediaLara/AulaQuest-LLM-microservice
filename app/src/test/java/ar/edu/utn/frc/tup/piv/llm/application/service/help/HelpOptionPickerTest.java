package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class HelpOptionPickerTest {


  private final List<String> titles = List.of("Configurar alertas", "Enviar recordatorios", "Exportar reportes");

  @ParameterizedTest
  @ValueSource(strings = {"1", "la 1", "la primera", "primera", "opción 1", "la primero"})
  void optionsAreChosenByPositionFirst(String message) {
    assertThat(HelpOptionPicker.pickOption(message, titles)).hasValue(0);
  }

  @ParameterizedTest
  @ValueSource(strings = {"2", "la 2", "la segunda", "el segundo"})
  void optionsAreChosenByPositionSecond(String message) {
    assertThat(HelpOptionPicker.pickOption(message, titles)).hasValue(1);
  }

  @Test
  void thirdAndLastOptionsAreRecognized() {
    assertThat(HelpOptionPicker.pickOption("la tercera", titles)).hasValue(2);
    assertThat(HelpOptionPicker.pickOption("la última", titles)).hasValue(2);
    assertThat(HelpOptionPicker.pickOption("la ultima", titles.subList(0, 2))).hasValue(1);
  }

  @Test
  void aPositionBeyondTheOfferedOptionsIsNotAChoice() {
    assertThat(HelpOptionPicker.pickOption("la 3", titles.subList(0, 2))).isEmpty();
    assertThat(HelpOptionPicker.pickOption("la tercera", titles.subList(0, 2))).isEmpty();
  }

  @Test
  void optionsCanBeChosenByNamingThem() {
    assertThat(HelpOptionPicker.pickOption("la de alertas", titles)).hasValue(0);
    assertThat(HelpOptionPicker.pickOption("quiero exportar", titles)).hasValue(2);
    assertThat(HelpOptionPicker.pickOption("reportes", titles)).hasValue(2);
  }

  @Test
  void anAmbiguousNameOrUnrelatedTextIsNotAChoice() {
    assertThat(HelpOptionPicker.pickOption("las dos", List.of("Enviar alertas", "Enviar avisos"))).isEmpty();
    assertThat(HelpOptionPicker.pickOption("enviar", List.of("Enviar alertas", "Enviar avisos"))).isEmpty();
    assertThat(HelpOptionPicker.pickOption("cómo cambio mi contraseña", titles)).isEmpty();
    assertThat(HelpOptionPicker.pickOption("necesito exportar muchos reportes de todos los cursos del año", titles)).isEmpty();
  }

  @Test
  void noOptionsOrBlankMessageIsNotAChoice() {
    assertThat(HelpOptionPicker.pickOption("1", List.of())).isEmpty();
    assertThat(HelpOptionPicker.pickOption("", titles)).isEmpty();
    assertThat(HelpOptionPicker.pickOption(null, titles)).isEmpty();
  }
}
