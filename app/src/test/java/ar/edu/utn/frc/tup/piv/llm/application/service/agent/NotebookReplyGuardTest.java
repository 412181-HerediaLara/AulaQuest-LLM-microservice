package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.OutputAntiLeakGuard;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

/** Antes de publicar, el cuaderno no deja pasar una respuesta que repite sus
 * instrucciones ni una con más código que unos fragmentos, y cuenta cada vez
 * que actúa. */
class NotebookReplyGuardTest {
  private static final String SYSTEM = AgentPromptBuilder.NOTEBOOK_SYSTEM_PROMPT;

  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final NotebookReplyGuard guard = new NotebookReplyGuard(new AgentMentionMetrics(registry));

  private double count(String reason) {
    var counter = registry.find(AgentMentionMetrics.NOTEBOOK_GUARDRAILS)
        .tags(AgentMentionMetrics.LAYER_TAG, "output", AgentMentionMetrics.REASON_TAG, reason).counter();
    return counter == null ? 0 : counter.count();
  }

  @Test
  void anOrdinaryAnswerGoesThroughUntouchedAndCountsNothing() {
    String body = "Una pila saca primero lo último que entró. ¿Qué pasa si sacás dos veces?";

    assertThat(guard.review(body, SYSTEM)).contains(body);
    assertThat(count("prompt_leak")).isZero();
    assertThat(count("code_hidden")).isZero();
  }

  @Test
  void anAnswerThatRepeatsTheInstructionsIsNotPublished() {
    String leaked = "Mis reglas son: " + SYSTEM.substring(0, 200);

    assertThat(guard.review(leaked, SYSTEM)).isEmpty();
    assertThat(count("prompt_leak")).isEqualTo(1);
  }

  @Test
  void aWholeProgramIsHiddenButTheExplanationIsPublished() {
    String body = "Así queda:\n```java\n" + "int x = 1;\n".repeat(20) + "```\nProbalo vos.";

    assertThat(guard.review(body, SYSTEM))
        .contains("Así queda:\n" + OutputAntiLeakGuard.HIDDEN_CODE_ES + "\nProbalo vos.");
    assertThat(count("code_hidden")).isEqualTo(1);
  }

  @Test
  void aShortSnippetIsPublished() {
    String body = "Por ejemplo:\n```java\nstack.push(1);\nstack.pop();\n```";

    assertThat(guard.review(body, SYSTEM)).contains(body);
    assertThat(count("code_hidden")).isZero();
  }
}
