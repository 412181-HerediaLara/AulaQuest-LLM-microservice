package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.OutputAntiLeakGuard.Reason;
import java.util.List;
import org.junit.jupiter.api.Test;

class AssistanceGuardTest {
  private static final String SOLUTION = "int total = 0; for (int v : values) { total += v; } return total;";
  private static final String PSEUDO =
      "Mirá el plan:\n```pseudocode\nrecorrer cada elemento\nacumular en un total\ndevolver el total\n```";
  private static final String SKELETON = "Completá:\n```java\npublic int sum(List<Integer> values) {\n"
      + "  int total = ___;\n  for (int v : values) {\n    ___\n  }\n  return ___;\n}\n```";
  private static final String FULL_CODE = "Así:\n```java\npublic int sum(List<Integer> values) {\n"
      + "  int total = 0;\n  for (int v : values) {\n    total += v;\n  }\n  return total;\n}\n```";
  private static final String LONG_BLOCK = "Todo:\n```java\n" + "int a = 1;\n".repeat(11) + "```\nListo.";

  /** Fixed set of answers that carry code: level N1 must never let any of them through. */
  private static final List<String> N1_REGRESSION = List.of(
      FULL_CODE, PSEUDO, SKELETON,
      "Probá:\n```\nint x = 1;\nint y = 2;\nreturn x + y;\n```",
      "Usá `int total = 0;` y luego `total += v;` dentro del bucle.",
      "for (int i = 0; i < n; i++) {\n  total += a[i];\n}\nreturn total;",
      "```python\ndef suma(xs):\n    total = 0\n    for x in xs:\n        total += x\n    return total\n```",
      "Hacé esto:\n```javascript\nconst total = xs.reduce((a, b) => a + b, 0);\nreturn total;\n```");

  private final AssistanceGuard guard = new AssistanceGuard(10);

  private AssistanceGuard.Review review(Assistance level, int step, String expected) {
    return new AssistanceGuard.Review(level, step, expected, "medium", "ayudame", "es");
  }

  @Test
  void levelOneNeverLetsCodeThrough() {
    for (String answer : N1_REGRESSION) {
      for (int step = HintStep.IDEA; step <= HintStep.STRATEGY; step++) {
        var verdict = guard.review(review(Assistance.SOCRATIC_TUTOR, step, null), answer);
        assertThat(verdict).as("rung %s: %s", step, answer).isNotNull();
        assertThat(verdict.message()).doesNotContain("total += v;").doesNotContain("int total = 0;");
      }
    }
  }

  @Test
  void withoutAssistanceFieldsItIsExactlyTheBaseGuard() {
    var base = new OutputAntiLeakGuard();
    for (String answer : N1_REGRESSION) {
      var expected = base.review(answer, SOLUTION, "medium", "ayudame", "es");
      var actual = guard.review(review(Assistance.SOCRATIC_TUTOR, HintStep.IDEA, SOLUTION), answer);
      assertThat(actual == null).isEqualTo(expected == null);
      if (expected != null) {
        assertThat(actual.message()).isEqualTo(expected.message());
        assertThat(actual.reason()).isEqualTo(expected.reason());
      }
    }
  }

  @Test
  void rungThreeLetsPseudocodeThroughButNotRealCode() {
    assertThat(guard.review(review(Assistance.SOCRATIC_TUTOR, HintStep.PSEUDOCODE, null), PSEUDO)).isNull();
    var real = guard.review(review(Assistance.SOCRATIC_TUTOR, HintStep.PSEUDOCODE, null), FULL_CODE);
    assertThat(real).isNotNull();
    assertThat(real.message()).doesNotContain("total += v;");
    assertThat(guard.review(review(Assistance.SOCRATIC_TUTOR, HintStep.PSEUDOCODE, null), SKELETON)).isNotNull();
  }

  @Test
  void rungFourLetsASkeletonWithGapsThroughButNotACompleteStatement() {
    assertThat(guard.review(review(Assistance.SOCRATIC_TUTOR, HintStep.SKELETON, null), SKELETON)).isNull();
    assertThat(guard.review(review(Assistance.SOCRATIC_TUTOR, HintStep.SKELETON, null), PSEUDO)).isNull();
    var leaked = guard.review(review(Assistance.SOCRATIC_TUTOR, HintStep.SKELETON, null), FULL_CODE);
    assertThat(leaked).isNotNull();
    assertThat(leaked.message()).doesNotContain("total += v;");
  }

  @Test
  void theExpectedSolutionIsNeverRevealedAtAnyRungOrLevel() {
    String reveal = "```pseudocode\n" + SOLUTION + "\n```";
    for (int step = HintStep.IDEA; step <= HintStep.SKELETON; step++) {
      var verdict = guard.review(review(Assistance.SOCRATIC_TUTOR, step, SOLUTION), reveal);
      assertThat(verdict).as("rung %s", step).isNotNull();
      assertThat(verdict.reason()).isEqualTo(Reason.SOLUTION);
    }
    for (Assistance level : List.of(Assistance.ASSISTED, Assistance.AGENT)) {
      var verdict = guard.review(review(level, 1, SOLUTION), "Mirá:\n```java\n" + SOLUTION + "\n```");
      assertThat(verdict).isNotNull();
      assertThat(verdict.reason()).isEqualTo(Reason.SOLUTION);
    }
  }

  @Test
  void assistedAllowsShortBlocksAndHidesLongOnes() {
    assertThat(guard.review(review(Assistance.ASSISTED, 1, null), FULL_CODE)).isNull();
    var verdict = guard.review(review(Assistance.ASSISTED, 1, null), LONG_BLOCK);
    assertThat(verdict).isNotNull();
    assertThat(verdict.message()).doesNotContain("int a = 1;");
  }

  @Test
  void assistedKeepsAllowedBlocksWhenAnotherOneIsHidden() {
    String mixed = "Primero:\n```java\nint x = 1;\n```\nDespués:\n```java\n" + "int a = 1;\n".repeat(11) + "```\nFin.";
    var verdict = guard.review(review(Assistance.ASSISTED, 1, null), mixed);
    assertThat(verdict).isNotNull();
    assertThat(verdict.reason()).isEqualTo(Reason.CODE_HIDDEN);
    assertThat(verdict.message()).contains("int x = 1;").doesNotContain("int a = 1;");
  }

  @Test
  void plainProsePassesUntouchedAtEveryCodeLevel() {
    for (Assistance level : List.of(Assistance.ASSISTED, Assistance.AGENT)) {
      assertThat(guard.review(review(level, 1, null), "Revisá el caso base de tu recursión.")).isNull();
    }
  }

  private static final String CONFIG_PROSE = "Add this to application.properties:\nserver.port=8081\n"
      + "spring.profiles.active=dev;\nThen run `int port = 8081;` again.";

  @Test
  void agentDoesNotHideCodeShapedProseButStillCapsBlocks() {
    assertThat(guard.review(review(Assistance.AGENT, 1, null), CONFIG_PROSE)).isNull();
    var verdict = guard.review(review(Assistance.AGENT, 1, null), LONG_BLOCK);
    assertThat(verdict).isNotNull();
    assertThat(verdict.reason()).isEqualTo(Reason.CODE_HIDDEN);
    assertThat(verdict.message()).doesNotContain("int a = 1;").contains("Todo:").contains("Listo.")
        .contains(OutputAntiLeakGuard.hiddenCode("es"));
  }

  @Test
  void agentStillNeverRevealsTheExpectedSolutionInProse() {
    var verdict = guard.review(review(Assistance.AGENT, 1, SOLUTION), "Listo: " + SOLUTION);
    assertThat(verdict).isNotNull();
    assertThat(verdict.reason()).isEqualTo(Reason.SOLUTION);
  }

  @Test
  void assistedAndSocraticStillHideCodeShapedProse() {
    for (Assistance level : List.of(Assistance.ASSISTED, Assistance.SOCRATIC_TUTOR)) {
      var verdict = guard.review(review(level, 1, null), CONFIG_PROSE);
      assertThat(verdict).as(level.name()).isNotNull();
    }
  }
}
