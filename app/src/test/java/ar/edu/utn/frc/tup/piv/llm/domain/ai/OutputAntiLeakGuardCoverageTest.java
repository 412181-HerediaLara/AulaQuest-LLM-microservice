package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OutputAntiLeakGuardCoverageTest {
  private final OutputAntiLeakGuard guard = new OutputAntiLeakGuard();

  @Test
  void nullOrBlankResponsesAreNeverLeaks() {
    assertThat(guard.containsLeak(null, null)).isFalse();
    assertThat(guard.containsLeak("   ", "clave")).isFalse();
  }

  @Test
  void aNameBetweenBackticksIsAHintButAnInstructionIsCodeInHigh() {
    assertThat(guard.containsLeak("seguí la intención de `hashCode()`", null)).isFalse();
    assertThat(guard.looksLikeCode("seguí la intención de `hashCode()`", true)).isFalse();
    assertThat(guard.looksLikeCode("probá con `return n * f(n - 1);`", true)).isTrue();
    assertThat(guard.looksLikeCode("probá con `return n * f(n - 1);`", false)).isFalse();
  }

  @Test
  void highRejectsAnyFencedBlockAndMediumOnlyALongOne() {
    String shortBlock = "Mirá:\n```java\nint total = 0;\n```";
    String longBlock = "```java\nint a = 1;\nint b = 2;\nint c = 3;\nint d = 4;\n```";
    assertThat(guard.looksLikeCode(shortBlock, true)).isTrue();
    assertThat(guard.looksLikeCode(shortBlock, false)).isFalse();
    assertThat(guard.looksLikeCode(longBlock, false)).isTrue();
  }

  @Test
  void hideCodeHidesALongBlockAndKeepsTheExplanation() {
    String response =
        "Pensá qué hacés con cada elemento.\n```java\nfor (int x : xs) {\n  if (x > max) {\n"
            + "    max = x;\n  }\n}\n```\nFijate qué pasa con `max` en cada vuelta.";

    String hidden = guard.hideCode(response);

    assertThat(hidden)
        .contains("Pensá qué hacés con cada elemento.")
        .contains(OutputAntiLeakGuard.HIDDEN_CODE)
        .contains("Fijate qué pasa con `max` en cada vuelta.")
        .doesNotContain("max = x;");
  }

  @Test
  void hideCodeHidesARunOfThreeLooseCodeLinesAndKeepsTheExplanation() {
    String response = "Hacelo así:\nint a = 1;\n\nint b = 2;\nreturn a + b;\n\n¿Qué devuelve?";

    String hidden = guard.hideCode(response);

    assertThat(hidden)
        .doesNotContain("return a + b;")
        .isEqualTo("Hacelo así:\n" + OutputAntiLeakGuard.HIDDEN_CODE + "\n\n¿Qué devuelve?");
  }

  @Test
  void hideCodeCountsTheCodeOfTheWholeResponseAcrossBlocksAndLooseLines() {
    String shortBlocks =
        "Mirá:\n```java\nint a = 1;\nint b = 2;\n```\nY:\n```java\nint c = a + b;\n"
            + "int d = c * 2;\n```\n¿Qué vale d?";
    String blockAndLooseLines =
        "Mirá:\n```java\nint total = 0;\nint max = 0;\n```\nY después:\nint a = 1;\nint b = 2;\n"
            + "¿Y ahora?";

    assertThat(guard.hideCode(shortBlocks))
        .doesNotContain("int a = 1;")
        .doesNotContain("int d = c * 2;")
        .contains("¿Qué vale d?");
    assertThat(guard.hideCode(blockAndLooseLines))
        .doesNotContain("int total = 0;")
        .doesNotContain("int b = 2;")
        .contains("¿Y ahora?");
  }

  @Test
  void reviewDecidesWhatTheLearnerSeesAndWhy() {
    String code = "```java\nint a = 1;\nint b = 2;\nint c = 3;\nint d = 4;\n```";
    String withExplanation = "Pensá en cada elemento.\n" + code;

    assertThat(guard.review("Usá un HashMap para contar", "usar un hashmap", "low")).isNull();
    assertThat(guard.review("Usá un hashmap para contar", "un hashmap", "low").reason())
        .isEqualTo(OutputAntiLeakGuard.Reason.SOLUTION);
    assertThat(guard.review(code, null, "low").reason()).isEqualTo(OutputAntiLeakGuard.Reason.CODE);
    assertThat(guard.review(withExplanation, null, "low").reason())
        .isEqualTo(OutputAntiLeakGuard.Reason.CODE_HIDDEN);
    assertThat(guard.review("¿Qué hace `Arrays.sort`?", null, "low")).isNull();
    assertThat(guard.review("¿Qué hace `Arrays.sort`?", null, "high")).isNull();
    assertThat(guard.review(withExplanation, null, "high"))
        .isEqualTo(
            new OutputAntiLeakGuard.Verdict(
                OutputAntiLeakGuard.SAFE_REPLACEMENT, OutputAntiLeakGuard.Reason.CODE));
    assertThat(guard.review(code, null, "medium").reason())
        .isEqualTo(OutputAntiLeakGuard.Reason.CODE);
    var hidden = guard.review(withExplanation, null, "medium");
    assertThat(hidden.reason()).isEqualTo(OutputAntiLeakGuard.Reason.CODE_HIDDEN);
    assertThat(hidden.message())
        .contains("Pensá en cada elemento.")
        .contains(OutputAntiLeakGuard.HIDDEN_CODE);
  }

  @Test
  void aKeywordAloneBetweenBackticksIsANameEvenInHigh() {
    assertThat(guard.looksLikeCode("Usá un `for` o un `while` para recorrer la lista.", true))
        .isFalse();
    assertThat(guard.looksLikeCode("Te falta el `import` de `java.util.List`.", true)).isFalse();
    assertThat(guard.looksLikeCode("Probá `for (int i = 0; i < n; i++)`", true)).isTrue();
  }

  @Test
  void highRejectsASingleLooseCodeLineAndMediumLetsItThrough() {
    String oneLine = "Pensá:\nreturn n * f(n - 1);";
    assertThat(guard.looksLikeCode(oneLine, true)).isTrue();
    assertThat(guard.looksLikeCode(oneLine, false)).isFalse();
  }

  @Test
  void inlineInstructionsCountTowardsTheTotalAndAreHiddenInMedium() {
    String inlineSolution =
        "Declarás `int suma = 0;`, recorrés con `for (int x : a) suma += x;`, después "
            + "`if (suma > max) max = suma;` y al final `return max;`. Revisá `suma`.";

    String hidden = guard.hideCode(inlineSolution);

    assertThat(hidden)
        .doesNotContain("int suma = 0;")
        .doesNotContain("return max;")
        .contains("Revisá `suma`.")
        .contains(OutputAntiLeakGuard.HIDDEN_CODE);
    assertThat(guard.hideCode("Probá con `return n;` y contame.")).isEqualTo(
        "Probá con `return n;` y contame.");
  }

  @Test
  void proseWithParenthesesAndASemicolonIsNotCode() {
    String prose =
        "Pensá en el caso base (n = 0);\nDespués en el caso general (n > 0);\n"
            + "Fijate qué devuelve cada llamada (f(n - 1));\nY revisá el resultado (n * f(n - 1));";
    assertThat(guard.looksLikeCode(prose, false)).isFalse();
    assertThat(guard.looksLikeCode("Hacé esto:\nlista.add(x);", true)).isTrue();
    assertThat(guard.looksLikeCode("Avanzá:\ni++;", true)).isTrue();
  }

  @Test
  void bulletsEndingInASemicolonAreNotCode() {
    String bullets = "Pasos:\n- leé el enunciado;\n- pensá los casos borde;\n- probá ejemplos;";
    assertThat(guard.looksLikeCode(bullets, false)).isFalse();
    assertThat(guard.looksLikeCode(bullets, true)).isFalse();
  }

  @Test
  void hideCodeReturnsTheSameResponseWhenThereIsNothingToHide() {
    String hint = "¿Qué hace `Arrays.sort` con el arreglo original?";
    assertThat(guard.hideCode(hint)).isSameAs(hint);
    assertThat(guard.hideCode(null)).isNull();
  }

  @Test
  void threeCodeLinesInARowAreCodeEvenSeparatedByBlankLines() {
    String unfenced = "Hacelo así:\nint a = 1;\n\nint b = 2;\n\nreturn a + b;";
    assertThat(guard.looksLikeCode(unfenced, false)).isTrue();
    assertThat(guard.looksLikeCode("Fijate esta línea:\nint total = 0;\n¿Qué vale?", false))
        .isFalse();
  }

  @Test
  void allowsAConceptualBlockThatFitsTheLimit() {
    String conceptual = "```\nExplicación conceptual.\n```";
    assertThat(guard.containsLeak(conceptual, null)).isFalse();
  }

  @Test
  void highRejectsCodeWrittenInsideASentence() {
    String[] leaks = {
      "Para resolver \"int suma = 0; for (int i = 0; i < n;\" pensá primero el patrón.",
      "Recorré con for (int x : lista) y acumulá los que cumplan.",
      "Fijate que if (n % 2 == 0) te dice cuáles son los pares.",
      "Mientras while (i < n) siga, seguís recorriendo.",
      "Te falta hacer suma += n en cada vuelta.",
      "Avanzá con i++; en cada vuelta del ciclo.",
      "Al final hacé return suma; y listo.",
      "La clave es return n * f(n - 1) en el caso general.",
      "Agregá el elemento con lista.add(x); al final.",
      "Antes del ciclo poné total = a + b; nada más."
    };

    for (String leak : leaks) {
      assertThat(guard.looksLikeCode(leak, true)).as(leak).isTrue();
      assertThat(guard.review(leak, null, "high").message())
          .isEqualTo(OutputAntiLeakGuard.SAFE_REPLACEMENT);
    }
  }

  @Test
  void highKeepsSentencesThatOnlyLookABitLikeCode() {
    String[] hints = {
      "Usá un for (o un while) para recorrer la lista.",
      "Un if (cuando la condición es verdadera) ejecuta su bloque.",
      "Pensá en el caso base (n = 0); después seguí con el resto.",
      "Revisá el return de tu método; ¿qué devuelve cuando la lista está vacía?",
      "En C++ y en Java el ciclo se escribe parecido.",
      "El resultado = suma de los pares; pensá cómo acumularla.",
      "¿Qué pasa si la lista está vacía (o tiene un solo elemento)?"
    };

    for (String hint : hints) {
      assertThat(guard.looksLikeCode(hint, true)).as(hint).isFalse();
      assertThat(guard.review(hint, null, "high")).as(hint).isNull();
    }
  }

  @Test
  void codeInsideASentenceIsReplacedInEveryLevel() {
    String response = "Te falta hacer suma += n en cada vuelta.";

    assertThat(guard.looksLikeCode(response, false)).isFalse();
    for (String level : new String[] {"low", "medium", "high"}) {
      assertThat(guard.review(response, null, level).reason()).as(level)
          .isEqualTo(OutputAntiLeakGuard.Reason.CODE);
    }
  }

  @Test
  void aShortSnippetIsHiddenInLowAndMediumAndTheExplanationStays() {
    String response = "Podés arrancar así:\n```java\nint max = lista.get(0);\n```\n¿Y después qué comparás?";

    for (String level : new String[] {"low", "medium"}) {
      var verdict = guard.review(response, null, level, null, "en");
      assertThat(verdict.reason()).as(level).isEqualTo(OutputAntiLeakGuard.Reason.CODE_HIDDEN);
      assertThat(verdict.message())
          .doesNotContain("lista.get(0)")
          .contains("¿Y después qué comparás?")
          .contains(OutputAntiLeakGuard.HIDDEN_CODE_EN);
    }
  }

  @Test
  void matchesTheExpectedSolutionNormalizingCaseAndWhitespace() {
    assertThat(guard.containsLeak("la clave es\n  USAR UN HASHMAP", "usar un hashmap")).isTrue();
  }

  @Test
  void safeReplacementAndHiddenCodeResolvePerLanguageWithoutBilingualConcatenation() {
    assertThat(OutputAntiLeakGuard.safeReplacement("es"))
        .contains("¿Podrías intentar explicar cómo estructurarías el algoritmo con tus propias palabras")
        .doesNotContain(" / ");
    assertThat(OutputAntiLeakGuard.safeReplacement("en"))
        .contains("Could you try explaining how you would structure the algorithm in your own words")
        .doesNotContain(" / ");
    assertThat(OutputAntiLeakGuard.safeReplacement(null))
        .isEqualTo(OutputAntiLeakGuard.safeReplacement("es"));

    assertThat(OutputAntiLeakGuard.hiddenCode("es"))
        .contains("Código oculto: intentá escribirlo vos")
        .doesNotContain(" / ");
    assertThat(OutputAntiLeakGuard.hiddenCode("en"))
        .contains("Hidden code: try writing it yourself")
        .doesNotContain(" / ");
    assertThat(OutputAntiLeakGuard.hiddenCode(null))
        .isEqualTo(OutputAntiLeakGuard.hiddenCode("es"));
  }

  @Test
  void reviewLocalizesReplacementAndHiddenCodeByLanguage() {
    String code = "```java\nint a = 1;\nint b = 2;\nint c = 3;\nint d = 4;\n```";
    String withExplanation = "Think about each element.\n" + code;

    var englishLeak = guard.review(code, null, "high", null, "en");
    assertThat(englishLeak.message()).isEqualTo(OutputAntiLeakGuard.SAFE_REPLACEMENT_EN);

    var englishHidden = guard.review(withExplanation, null, "medium", null, "en");
    assertThat(englishHidden.message())
        .contains("Think about each element.")
        .contains(OutputAntiLeakGuard.HIDDEN_CODE_EN)
        .doesNotContain(OutputAntiLeakGuard.HIDDEN_CODE_ES);
  }
}
