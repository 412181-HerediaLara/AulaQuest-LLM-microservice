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
  void hideCodeHidesARunOfCodeLinesAndKeepsShortBlocks() {
    String response =
        "Mirá:\n```java\nint total = 0;\n```\nY después:\nint a = 1;\n\nint b = 2;\n"
            + "return a + b;\n\n¿Qué devuelve?";

    String hidden = guard.hideCode(response);

    assertThat(hidden)
        .contains("int total = 0;")
        .doesNotContain("return a + b;")
        .endsWith(OutputAntiLeakGuard.HIDDEN_CODE + "\n\n¿Qué devuelve?");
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
  void matchesTheExpectedSolutionNormalizingCaseAndWhitespace() {
    assertThat(guard.containsLeak("la clave es\n  USAR UN HASHMAP", "usar un hashmap")).isTrue();
  }
}
