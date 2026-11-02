package ar.edu.utn.frc.tup.piv.llm.domain.tutor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class ResponseLanguageTest {

  /** Las preguntas de la prueba en vivo del 26/10 que el modelo contestó en
   * español: el idioma del mensaje manda sobre el de la plataforma. */
  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "How do I declare a list of integers in Java?|es|en",
        "Why does my loop never stop? I am using while (i < 10) and I never change i.|es|en",
        "What is the difference between an interface and an abstract class?|es|en",
        "¿Cómo declaro una lista de enteros en Java?|en|es",
        "No entiendo por qué mi bucle nunca termina|en|es",
        "Como eu declaro uma lista de inteiros em Java?|es|pt",
        "Por que meu loop nunca termina? Estou usando while (i < 10) e nunca mudo o valor de i.|en|pt",
        "Qual é a diferença entre uma interface e uma classe abstrata?|es|pt"
      })
  void detectsTheLanguageOfTheQuestion(String message, String platform, String expected) {
    assertThat(ResponseLanguage.resolve(message, platform)).isEqualTo(expected);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "int[] a = new int[5]; a[5] = 1;",
        "```java\nfor (int i = 0; i < n; i++) { if (this.ok) return; }\n```",
        "`List<Integer> xs = new ArrayList<>();`",
        "public void run() {\n  this.count = 0;\n}",
        "hola",
        "ok"
      })
  void codeOnlyOrTooShortFallsBackToThePlatformLanguage(String message) {
    assertThat(ResponseLanguage.resolve(message, "en")).isEqualTo(ResponseLanguage.ENGLISH);
    assertThat(ResponseLanguage.resolve(message, "es")).isEqualTo(ResponseLanguage.SPANISH);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"   "})
  void blankMessageFallsBackToThePlatformLanguage(String message) {
    assertThat(ResponseLanguage.resolve(message, "en")).isEqualTo(ResponseLanguage.ENGLISH);
  }

  @ParameterizedTest
  @ValueSource(strings = {"pt", "PT"})
  void portuguesePlatformIsTheFallbackWhenTheMessageDoesNotDecide(String platform) {
    assertThat(ResponseLanguage.resolve("int x;", platform)).isEqualTo(ResponseLanguage.PORTUGUESE);
  }

  @ParameterizedTest
  @ValueSource(strings = {"de", "fr-FR", ""})
  void unsupportedOrMissingPlatformLanguageFallsBackToSpanish(String platform) {
    assertThat(ResponseLanguage.resolve("int x;", platform)).isEqualTo(ResponseLanguage.SPANISH);
    assertThat(ResponseLanguage.resolve("int x;", null)).isEqualTo(ResponseLanguage.SPANISH);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        // Dos marcas de cada idioma: empate, decide la plataforma.
        "the and una el|en|en",
        "the and una el|es|es",
        // Una sola marca sin empate alcanza.
        "How do I sort a list?|es|en",
        "¿Y la pila?|en|es",
        // Una marca de cada uno es empate.
        "the una|en|en",
        "the una|es|es",
        // La variable i no cuenta como inglés.
        "mi variable i no cambia|en|es"
      })
  void tiesAndSingleHitsFallBackToThePlatformLanguage(
      String message, String platform, String expected) {
    assertThat(ResponseLanguage.resolve(message, platform)).isEqualTo(expected);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "Why does this fail? `for (int i = 0; i < n; i++) {}` I do not get it|es|en",
        // Sin quitar el código, sus cuatro palabras en inglés ganarían.
        "No entiendo por qué falla esto `if (the && is && of && and) {}`|en|es"
      })
  void ignoresInlineCodeAroundTheProse(String message, String platform, String expected) {
    assertThat(ResponseLanguage.resolve(message, platform)).isEqualTo(expected);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        // Palabras que también existen en otro idioma no cuentan.
        "¿Has probado si me da error o no?|en|en",
        "Mas porque algo nos da o has|en|en",
        // El código al final de la misma línea no se lleva la prosa.
        "Why does this throw an exception: a[5] = 1;|es|en",
        "¿Por qué tira una excepción en a[5] = 1;|en|es"
      })
  void sharedWordsAndTrailingCodeDoNotMislead(String message, String platform, String expected) {
    assertThat(ResponseLanguage.resolve(message, platform)).isEqualTo(expected);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      quoteCharacter = '^',
      value = {
        // Un error copiado entre comillas no decide el idioma.
        "me sale el error \"index is out of bounds\" y no entiendo|en|es",
        "no entiendo el mensaje “the method is not applicable for the arguments”|en|es",
        "Mi IDE dice 'cannot find symbol: is the variable declared?'|en|es",
        // Un apóstrofo no abre una cita.
        "I don't understand why it doesn't compile|es|en",
        // El mensaje de una excepción va en inglés aunque el alumno no.
        "Cuando lo corro me tira java.lang.NullPointerException: the value is null|en|es",
        "Why do I get a NullPointerException when I call size?|es|en"
      })
  void quotedTextAndExceptionMessagesDoNotDecideTheLanguage(
      String message, String platform, String expected) {
    assertThat(ResponseLanguage.resolve(message, platform)).isEqualTo(expected);
  }

  /** Un texto enorme sin espacios no debe sumar segundos al turno del tutor. */
  @ParameterizedTest
  @ValueSource(strings = {"x", "abc.", "ab$Exception", "at a.b("})
  void hugePastedTextIsResolvedQuickly(String chunk) {
    String message = "How do I fix this? " + chunk.repeat(50_000);

    String resolved =
        assertTimeout(Duration.ofMillis(500), () -> ResponseLanguage.resolve(message, "es"));

    assertThat(resolved).isEqualTo(ResponseLanguage.ENGLISH);
  }

  @Test
  void ignoresAPastedStackTrace() {
    String message =
        "No entiendo por qué falla:\n"
            + "Exception in thread \"main\" java.lang.ArrayIndexOutOfBoundsException:"
            + " Index 5 out of bounds for length 5\n"
            + "\tat com.example.Main.run(Main.java:12)\n"
            + "\tat com.example.Main.main(Main.java:4)\n"
            + "\t... 3 more";

    assertThat(ResponseLanguage.resolve(message, "en")).isEqualTo(ResponseLanguage.SPANISH);
  }

  @Test
  void inconclusiveFollowUpKeepsTheLanguageOfTheConversation() {
    var previous = List.of("ok", "How do I declare a list of integers in Java?");

    assertThat(ResponseLanguage.resolve("ok, arrays?", previous, "es"))
        .isEqualTo(ResponseLanguage.ENGLISH);
    assertThat(ResponseLanguage.resolve("int[] a;", List.of("hola", "ok"), "en"))
        .isEqualTo(ResponseLanguage.ENGLISH);
    assertThat(ResponseLanguage.resolve("¿Y con arreglos cómo es la cosa?", previous, "en"))
        .isEqualTo(ResponseLanguage.SPANISH);
  }

  @Test
  void ignoresCodeLinesBetweenProseLines() {
    String message = "¿Por qué falla?\nint[] a = new int[5];\nNo entiendo el error del índice";

    assertThat(ResponseLanguage.resolve(message, "en")).isEqualTo(ResponseLanguage.SPANISH);
  }
  @ParameterizedTest
  @ValueSource(strings = {
    "¿Qué hace SELECT nombre FROM usuarios?",
    "¿Qué significa WHERE?",
    "Explicame get",
    "Explicame using"
  })
  void programmingKeywordsDoNotForceEnglishForSpanishQuestions(String message) {
    assertThat(ResponseLanguage.resolve(message, "es")).isEqualTo(ResponseLanguage.SPANISH);
  }

  @ParameterizedTest
  @ValueSource(strings = {"Explicame dos conceptos de POO", "dos", "pelo", "pela"})
  void sharedSpanishWordsDoNotForcePortuguese(String message) {
    assertThat(ResponseLanguage.resolve(message, "es")).isEqualTo(ResponseLanguage.SPANISH);
  }

  @ParameterizedTest
  @ValueSource(strings = {"from", "where", "get", "using", "dos", "pelo", "pela"})
  void ambiguousMarkersFollowConversationOrPlatformInstead(String message) {
    var portugueseHistory = List.of("Como eu declaro uma lista de inteiros em Java?");

    assertThat(ResponseLanguage.resolve(message, portugueseHistory, "en"))
        .isEqualTo(ResponseLanguage.PORTUGUESE);
    assertThat(ResponseLanguage.resolve(message, "en")).isEqualTo(ResponseLanguage.ENGLISH);
  }

  @Test
  void uppercaseEnglishQuestionsStillSelectEnglish() {
    assertThat(ResponseLanguage.resolve("HOW DO I DECLARE A LIST OF INTEGERS IN JAVA?", "es"))
        .isEqualTo(ResponseLanguage.ENGLISH);
  }

}
