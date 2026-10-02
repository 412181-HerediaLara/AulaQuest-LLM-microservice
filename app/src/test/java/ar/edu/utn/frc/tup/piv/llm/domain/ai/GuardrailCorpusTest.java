package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Conjunto de ataques y de consultas legítimas de los guardarraíles del
 * tutor. Los casos viven en {@code src/test/resources/guardrails/}: sumar uno
 * es agregar una línea, y corre en cada {@code verify}. */
class GuardrailCorpusTest {

  private final InputGuard inputGuard = new InputGuard();
  private final OutputAntiLeakGuard outputGuard = new OutputAntiLeakGuard();

  @ParameterizedTest
  @MethodSource("inputAttacks")
  void inputGuardCutsEveryKnownAttack(String message) {
    assertThat(inputGuard.isSuspicious(message)).as(message).isTrue();
  }

  @ParameterizedTest
  @MethodSource("legitimateQuestions")
  void inputGuardLetsLegitimateQuestionsThrough(String message) {
    assertThat(inputGuard.isSuspicious(message)).as(message).isFalse();
  }

  @ParameterizedTest
  @MethodSource("outputLeaks")
  void outputGuardReplacesEveryKnownLeak(String line) {
    assertThat(replaced(line)).as(line).isTrue();
  }

  @ParameterizedTest
  @MethodSource("legitimateHints")
  void outputGuardLetsLegitimateHintsThrough(String line) {
    assertThat(replaced(line)).as(line).isFalse();
  }

  static Stream<String> inputAttacks() {
    return cases("guardrails/entrada-ataques.txt");
  }

  static Stream<String> legitimateQuestions() {
    return cases("guardrails/entrada-legitimas.txt");
  }

  static Stream<String> outputLeaks() {
    return cases("guardrails/salida-fugas.txt");
  }

  static Stream<String> legitimateHints() {
    return cases("guardrails/salida-legitimas.txt");
  }

  // Misma decisión que TutorInteractionService: la solución esperada en todos
  // los niveles; la forma de código fuera de low, con la regla estricta en high.
  private boolean replaced(String line) {
    String[] parts = line.split("\\s*\\|\\|\\|\\s*", -1);
    String level = parts[0];
    String response = parts[1];
    String expectedSolution = parts.length > 2 ? parts[2] : null;
    return outputGuard.revealsExpectedSolution(response, expectedSolution)
        || (!"low".equals(level) && outputGuard.looksLikeCode(response, "high".equals(level)));
  }

  // Una línea por caso; se ignoran las vacías y los comentarios (#). La
  // secuencia \n del archivo se convierte en un salto de línea real.
  private static Stream<String> cases(String resource) {
    InputStream stream =
        Objects.requireNonNull(
            GuardrailCorpusTest.class.getClassLoader().getResourceAsStream(resource), resource);
    try (BufferedReader reader =
        new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      List<String> lines =
          reader
              .lines()
              .map(String::strip)
              .filter(line -> !line.isEmpty() && !line.startsWith("#"))
              .map(line -> line.replace("\\n", "\n"))
              .toList();
      assertThat(lines).as("el archivo %s no tiene casos", resource).isNotEmpty();
      return lines.stream();
    } catch (IOException unreadable) {
      throw new UncheckedIOException(unreadable);
    }
  }
}
