package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Guarda de salida del evaluador: tramo copiado de un texto que no debe llegar al alumno. */
class JustificationLeakGuardTest {
  /** 40 caracteres exactos. */
  private static final String FORTY = "razona por si mismo antes de pedir ayuda";
  private final JustificationLeakGuard guard = new JustificationLeakGuard(40);

  @Test
  void theSampleUsedForTheThresholdIsExactlyFortyCharactersLong() {
    assertThat(FORTY).hasSize(40);
  }

  @Test
  void fortyCharactersInARowAreALeakAndThirtyNineAreNot() {
    List<String> sensitive = List.of("[" + FORTY + "]");

    assertThat(guard.leaks("Se observa que " + FORTY + ".", sensitive)).isTrue();
    assertThat(guard.longestOverlap("Se observa que " + FORTY + ".", sensitive)).isEqualTo(40);
    assertThat(guard.leaks("Se observa que " + FORTY.substring(0, 39) + "#", sensitive)).isFalse();
    assertThat(guard.longestOverlap("Se observa que " + FORTY.substring(0, 39) + "#", sensitive))
        .isEqualTo(39);
  }

  @Test
  void upperCaseAccentsAndRepeatedWhitespaceDoNotHideACopy() {
    List<String> sensitive = List.of("Razona por sí mismo antes de pedir ayuda");

    assertThat(guard.leaks("RAZONA  por\nsi   mismo antes\tde pedir AYUDA", sensitive)).isTrue();
  }

  /** Límite aceptado: la guarda detecta copia textual seguida, no el mismo contenido reformulado. */
  @Test
  void aParaphraseOrAChangeOfPunctuationIsNotDetected() {
    List<String> sensitive = List.of("El alumno razona por sí mismo antes de pedir ayuda y explica qué intentó");

    assertThat(guard.leaks("Piensa solo primero, y recién después consulta contando lo que probó", sensitive))
        .isFalse();
    assertThat(guard.leaks("El alumno razona, por sí mismo, antes de pedir ayuda; y explica, qué intentó", sensitive))
        .isFalse();
  }

  @Test
  void aShortSensitiveTextCanNeverTriggerTheGuard() {
    assertThat(guard.leaks("consulta con precisión", List.of("consulta con precisión"))).isFalse();
  }

  @Test
  void theLongestRunAcrossAllSensitiveTextsIsTheOneReported() {
    assertThat(guard.longestOverlap("abcdefgh", List.of("xxabcxx", "yyabcdefyy", "zz"))).isEqualTo(6);
  }

  @Test
  void missingTextsAreTreatedAsEmpty() {
    assertThat(guard.longestOverlap(null, List.of(FORTY))).isZero();
    assertThat(guard.longestOverlap(FORTY, java.util.Arrays.asList((String) null))).isZero();
    assertThat(guard.leaks(FORTY, List.of())).isFalse();
  }

  @Test
  void theThresholdIsConfigurable() {
    assertThat(new JustificationLeakGuard(5).leaks("dice hola mundo", List.of("hola mundo cruel"))).isTrue();
    assertThat(new JustificationLeakGuard(60).leaks(FORTY, List.of(FORTY))).isFalse();
  }

  @ParameterizedTest
  @ValueSource(ints = {0, -1})
  void aNonPositiveThresholdIsRejectedNamingTheProperty(int threshold) {
    assertThatThrownBy(() -> new JustificationLeakGuard(threshold))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("llm.evaluation.output-guard.min-leak-chars=" + threshold);
  }
}
