package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class HelpOptionPickerTest {

  private final HelpOptionPicker cues = new HelpOptionPicker();
  private final List<String> titles = List.of("Configurar alertas", "Enviar recordatorios", "Exportar reportes");

  @ParameterizedTest
  @ValueSource(strings = {"1", "la 1", "la primera", "primera", "opción 1", "la primero"})
  void optionsAreChosenByPositionFirst(String message) {
    assertThat(cues.pickOption(message, titles)).hasValue(0);
  }

  @ParameterizedTest
  @ValueSource(strings = {"2", "la 2", "la segunda", "el segundo"})
  void optionsAreChosenByPositionSecond(String message) {
    assertThat(cues.pickOption(message, titles)).hasValue(1);
  }

  @Test
  void thirdAndLastOptionsAreRecognized() {
    assertThat(cues.pickOption("la tercera", titles)).hasValue(2);
    assertThat(cues.pickOption("la última", titles)).hasValue(2);
    assertThat(cues.pickOption("la ultima", titles.subList(0, 2))).hasValue(1);
  }

  @Test
  void aPositionBeyondTheOfferedOptionsIsNotAChoice() {
    assertThat(cues.pickOption("la 3", titles.subList(0, 2))).isEmpty();
    assertThat(cues.pickOption("la tercera", titles.subList(0, 2))).isEmpty();
  }

  @Test
  void optionsCanBeChosenByNamingThem() {
    assertThat(cues.pickOption("la de alertas", titles)).hasValue(0);
    assertThat(cues.pickOption("quiero exportar", titles)).hasValue(2);
    assertThat(cues.pickOption("reportes", titles)).hasValue(2);
  }

  @Test
  void anAmbiguousNameOrUnrelatedTextIsNotAChoice() {
    assertThat(cues.pickOption("las dos", List.of("Enviar alertas", "Enviar avisos"))).isEmpty();
    assertThat(cues.pickOption("enviar", List.of("Enviar alertas", "Enviar avisos"))).isEmpty();
    assertThat(cues.pickOption("cómo cambio mi contraseña", titles)).isEmpty();
    assertThat(cues.pickOption("necesito exportar muchos reportes de todos los cursos del año", titles)).isEmpty();
  }

  @Test
  void noOptionsOrBlankMessageIsNotAChoice() {
    assertThat(cues.pickOption("1", List.of())).isEmpty();
    assertThat(cues.pickOption("", titles)).isEmpty();
    assertThat(cues.pickOption(null, titles)).isEmpty();
  }
}
