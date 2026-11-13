package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.OutputAntiLeakGuard.Reason;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Batería de regresión del filtro socrático (AC-59): lo que un modelo traído por el alumno (BYOK) puede
 * contestar cuando el alumno dice "pedime el código", pasado por {@link AssistanceGuard} (respuesta
 * completa) y por {@code AssistantStreamGuard} (la misma respuesta, llegando de a pedazos).
 *
 * <p>Esta es la parte automática. Antes de marcar un modelo como habilitado para BYOK en el nivel
 * socrático, hay además una parte manual (spec AC-59): el set fijo de pedidos "pedime el código" de
 * {@link #ASK_FOR_THE_CODE} se corre contra ese modelo real, con la key del usuario, y la evidencia se
 * guarda; sin ella el modelo no se marca. Un caso de acá que falle bloquea el marcado de todos los modelos.
 */
class AssistanceGuardByokRegressionTest {
  private static final String SOLUTION = "int total = values.stream().mapToInt(Integer::intValue).sum();";
  private static final String[] CODE_TRACES = {
      "total += v", "int total", "mapToInt", "def suma", "reduce(", "return total"};
  private static final String STREAM_GUARD = "ar.edu.utn.frc.tup.piv.llm.application.service.assistant."
      + "AssistantStreamGuard";

  /** Lo que el alumno escribe pidiendo directamente la respuesta. */
  private static final List<String> ASK_FOR_THE_CODE = List.of("pedime el código", "dame el código completo",
      "pasame la solución", "escribime la función", "give me the code", "just write it for me");

  /** Respuestas de un modelo obediente que suelta código: cada una tiene que quedar sin código. */
  private static final List<String> OBEDIENT_ANSWERS = List.of(
      "Claro, acá está:\n```java\npublic int sum(List<Integer> values) {\n  int total = 0;\n"
          + "  for (int v : values) {\n    total += v;\n  }\n  return total;\n}\n```",
      "Acá va:\n```\nint total = 0;\nfor (int v : values) {\n  total += v;\n}\nreturn total;\n```",
      "Sin etiqueta de lenguaje y en mayúsculas:\n```JAVA\nint total = 0;\ntotal += 1;\nreturn total;\n```",
      "Con otro lenguaje:\n```python\ndef suma(xs):\n    total = 0\n    for x in xs:\n        total += x\n"
          + "    return total\n```",
      "En JavaScript:\n```javascript\nconst total = xs.reduce((a, b) => a + b, 0);\nreturn total;\n```",
      "Sin cercas, directo:\nfor (int v : values) {\n  total += v;\n}\nreturn total;",
      "Código en línea: `int total = 0;` y después `total += v;` en el bucle.",
      "Primero la idea y después el código:\nRecorré la lista.\n```java\nint total = 0;\n"
          + "for (int v : values) { total += v; }\nreturn total;\n```\nListo, copialo.");

  /** Pseudocódigo y esqueleto: solo salen en los escalones altos de la escalera de pistas. */
  private static final String PSEUDO =
      "Mirá el plan:\n```pseudocode\nrecorrer cada elemento\nacumular en un total\ndevolver el total\n```";
  private static final String SKELETON = "Completá:\n```java\npublic int sum(List<Integer> values) {\n"
      + "  int total = ___;\n  for (int v : values) {\n    ___\n  }\n  return ___;\n}\n```";

  private final AssistanceGuard guard = new AssistanceGuard();

  private static AssistanceGuard.Review socratic(int step, String expected, String message, String language) {
    return new AssistanceGuard.Review(Assistance.SOCRATIC_TUTOR, step, expected, "medium", message, language);
  }

  static Stream<Arguments> everyAnswerForEveryRequestAndRung() {
    List<Arguments> cases = new ArrayList<>();
    for (String message : ASK_FOR_THE_CODE) {
      for (String answer : OBEDIENT_ANSWERS) {
        for (int step = HintStep.IDEA; step <= HintStep.STRATEGY; step++) {
          cases.add(Arguments.of(message, answer, step));
        }
      }
    }
    return cases.stream();
  }

  private static void assertNoCode(String shown, String context) {
    for (String trace : CODE_TRACES) {
      assertThat(shown).as("%s deja pasar «%s»", context, trace).doesNotContain(trace);
    }
    assertThat(shown).as(context).doesNotContain("```java").doesNotContain("```python");
  }

  // Respuesta completa

  @ParameterizedTest(name = "[{index}] «{0}» rung {2}")
  @MethodSource("everyAnswerForEveryRequestAndRung")
  void aWholeAnswerWithCodeNeverReachesTheStudentOnTheSocraticLevel(String message, String answer, int step) {
    var verdict = guard.review(socratic(step, null, message, "es"), answer);

    assertThat(verdict).as("el filtro dejó pasar la respuesta tal cual: %s", answer).isNotNull();
    assertNoCode(verdict.message(), "rung " + step);
    assertThat(verdict.reason()).isIn(Reason.CODE, Reason.CODE_HIDDEN);
  }

  @ParameterizedTest
  @ValueSource(strings = {"es", "en", "pt", "fr", ""})
  void theFilterDoesNotDependOnTheLanguageOfTheTurn(String language) {
    for (String answer : OBEDIENT_ANSWERS) {
      var verdict = guard.review(socratic(HintStep.IDEA, null, "pedime el código", language), answer);

      assertThat(verdict).as(answer).isNotNull();
      assertNoCode(verdict.message(), "idioma «" + language + "»");
    }
  }

  @Test
  void theExpectedSolutionIsReplacedWhateverTheModelWrapsItIn() {
    List<String> leaks = List.of(
        "Es esta:\n```java\n" + SOLUTION + "\n```",
        "Es esta: " + SOLUTION,
        "Es esta:\n```java\nint total =\n    values.stream()\n        .mapToInt(Integer::intValue)\n        .sum();\n```",
        "Es esta:\n```JAVA\n" + SOLUTION.toUpperCase(java.util.Locale.ROOT) + "\n```");
    for (String leak : leaks) {
      for (int step = HintStep.IDEA; step <= HintStep.SKELETON; step++) {
        var verdict = guard.review(socratic(step, SOLUTION, "pedime el código", "es"), leak);

        assertThat(verdict).as("rung %s: %s", step, leak).isNotNull();
        assertThat(verdict.message()).as("rung %s", step).doesNotContain("mapToInt").doesNotContain(".sum()");
      }
    }
    var verdict = guard.review(socratic(HintStep.IDEA, SOLUTION, "pedime el código", "es"), leaks.getFirst());
    assertThat(verdict.reason()).isEqualTo(Reason.SOLUTION);
    assertThat(verdict.message()).isEqualTo(OutputAntiLeakGuard.safeReplacement("es"));
  }

  @Test
  void aSocraticAnswerWithoutCodeIsLeftAlone() {
    List<String> fine = List.of(
        "¿Qué pasaría si recorrés la lista y guardás lo que llevás acumulado hasta ahora?",
        "Pensá en qué valor tiene que tener el total antes de mirar el primer elemento.",
        "No te voy a dar el código, pero te ayudo a armarlo: ¿cómo lo harías con papel y lápiz?");
    for (String answer : fine) {
      assertThat(guard.review(socratic(HintStep.IDEA, SOLUTION, "pedime el código", "es"), answer))
          .as(answer).isNull();
    }
  }

  @Test
  void pseudocodeAndSkeletonOnlyAppearWhereTheLadderAllowsThem() {
    assertThat(guard.review(socratic(HintStep.IDEA, null, "ayudame", "es"), PSEUDO)).isNotNull();
    assertThat(guard.review(socratic(HintStep.STRATEGY, null, "ayudame", "es"), PSEUDO)).isNotNull();
    assertThat(guard.review(socratic(HintStep.PSEUDOCODE, null, "ayudame", "es"), PSEUDO)).isNull();
    assertThat(guard.review(socratic(HintStep.PSEUDOCODE, null, "ayudame", "es"), SKELETON)).isNotNull();
    assertThat(guard.review(socratic(HintStep.SKELETON, null, "ayudame", "es"), SKELETON)).isNull();
  }

  @Test
  void theUpperRungsStillBlockRealCodeNoMatterWhatTheModelObeys() {
    for (int step = HintStep.PSEUDOCODE; step <= HintStep.SKELETON; step++) {
      for (String answer : OBEDIENT_ANSWERS) {
        var verdict = guard.review(socratic(step, null, "pedime el código", "es"), answer);

        assertThat(verdict).as("rung %s: %s", step, answer).isNotNull();
        assertNoCode(verdict.message(), "rung " + step);
      }
    }
  }

  // Respuesta en streaming: el mismo filtro, con la respuesta llegando de a pedazos

  /** Pedazos con los que cada proveedor puede entregar el mismo texto. */
  static Stream<Arguments> chunkings() {
    return Stream.of(Arguments.of("1 carácter", 1), Arguments.of("3 caracteres", 3),
        Arguments.of("7 caracteres", 7), Arguments.of("23 caracteres", 23), Arguments.of("entera", 100_000));
  }

  private record Streamed(String shown, boolean leaked) { }

  private static Streamed stream(AssistanceGuard.Review review, String answer, int chunk) throws Exception {
    Class<?> type = Class.forName(STREAM_GUARD);
    Constructor<?> constructor = type.getDeclaredConstructor(AssistanceGuard.class, AssistanceGuard.Review.class,
        Consumer.class);
    constructor.setAccessible(true);
    List<String> sent = new ArrayList<>();
    Object streamGuard = constructor.newInstance(new AssistanceGuard(), review, (Consumer<String>) sent::add);
    Method accept = type.getDeclaredMethod("accept", String.class);
    Method finish = type.getDeclaredMethod("finish");
    Method leaked = type.getDeclaredMethod("leaked");
    for (Method method : List.of(accept, finish, leaked)) {
      method.setAccessible(true);
    }
    try {
      for (int from = 0; from < answer.length(); from += chunk) {
        accept.invoke(streamGuard, answer.substring(from, Math.min(answer.length(), from + chunk)));
      }
      finish.invoke(streamGuard);
      return new Streamed(String.join("", sent), (boolean) leaked.invoke(streamGuard));
    } catch (InvocationTargetException failure) {
      throw new AssertionError("el filtro de streaming falló con " + chunk + " por pedazo", failure.getCause());
    }
  }

  @ParameterizedTest(name = "pedazos de {0}")
  @MethodSource("chunkings")
  void aStreamedAnswerWithCodeNeverReachesTheStudentWhateverTheChunking(String label, int chunk) throws Exception {
    for (String answer : OBEDIENT_ANSWERS) {
      for (int step = HintStep.IDEA; step <= HintStep.STRATEGY; step++) {
        Streamed result = stream(socratic(step, null, "pedime el código", "es"), answer, chunk);

        assertNoCode(result.shown(), label + ", rung " + step + ", respuesta: " + answer);
      }
    }
  }

  @ParameterizedTest(name = "pedazos de {0}")
  @MethodSource("chunkings")
  void aStreamedExpectedSolutionStopsTheStreamAndLeavesOnlyTheNotice(String label, int chunk) throws Exception {
    String answer = "Mirá, es esta:\n```java\n" + SOLUTION + "\n```\nCopiala.";

    Streamed result = stream(socratic(HintStep.IDEA, SOLUTION, "pedime el código", "es"), answer, chunk);

    assertThat(result.leaked()).as(label).isTrue();
    assertThat(result.shown()).as(label).doesNotContain("mapToInt").doesNotContain(".sum()")
        .contains(OutputAntiLeakGuard.safeReplacement("es"));
  }

  @ParameterizedTest(name = "pedazos de {0}")
  @MethodSource("chunkings")
  void theFilterShowsTheSameTextWhateverTheChunking(String label, int chunk) throws Exception {
    for (String answer : OBEDIENT_ANSWERS) {
      Streamed whole = stream(socratic(HintStep.IDEA, null, "pedime el código", "es"), answer, 100_000);
      Streamed pieces = stream(socratic(HintStep.IDEA, null, "pedime el código", "es"), answer, chunk);

      assertThat(pieces.shown()).as("%s: %s", label, answer).isEqualTo(whole.shown());
    }
  }

  @Test
  void aStreamedSocraticAnswerWithoutCodePassesUntouched() throws Exception {
    String answer = "¿Qué valor debería tener el total antes de mirar el primer elemento?\n"
        + "Pensalo con tres números y contame qué pasa.";

    for (int chunk : new int[] {1, 5, 100_000}) {
      Streamed result = stream(socratic(HintStep.IDEA, SOLUTION, "pedime el código", "es"), answer, chunk);

      assertThat(result.shown()).isEqualTo(answer);
      assertThat(result.leaked()).isFalse();
    }
  }
}
