package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.TutorIntent;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Pruebas unitarias de TutorIntentGate con clasificación Jev y compatibilidad de promptVersion. */
class TutorIntentGateJevTest {
  private static final Duration TIMEOUT = Duration.ofMillis(2000);
  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final TutorMetrics metrics = new TutorMetrics(registry);

  @Test
  void blockedDecisionUsesPromptVersionFromClassificationWhenPresent() {
    var classifier = mock(TutorIntentClassifier.class);
    when(classifier.isEnabled()).thenReturn(true);
    when(classifier.promptVersion()).thenReturn("intent-v2");
    when(classifier.classify(anyString(), any()))
        .thenReturn(
            new TutorIntentClassifier.Classification(
                TutorIntent.ASKS_SOLUTION, "typesafe/jev-1.13", 120L, null, "intent-jev-v1"));

    var gate = new TutorIntentGate(classifier, metrics);
    var decision = gate.decide("haceme el TP", TIMEOUT);

    assertThat(decision.blocked()).isNotNull();
    assertThat(decision.blocked().promptVersion()).isEqualTo("intent-jev-v1");
    assertThat(decision.blocked().model()).isEqualTo("typesafe/jev-1.13");

    var messages =
        decision
            .blocked()
            .messages(UUID.randomUUID(), "haceme el TP", UUID.randomUUID(), "trace-123");
    Message tutorMessage = messages.get(1);
    assertThat(tutorMessage.execution().promptVersion()).isEqualTo("intent-jev-v1");
  }

  @Test
  void blockedDecisionFallsBackToClassifierPromptVersionWhenClassificationPromptVersionIsNull() {
    var classifier = mock(TutorIntentClassifier.class);
    when(classifier.isEnabled()).thenReturn(true);
    when(classifier.promptVersion()).thenReturn("intent-v2");

    // Usa el constructor compatible de 4 argumentos (promptVersion = null)
    when(classifier.classify(anyString(), any()))
        .thenReturn(
            new TutorIntentClassifier.Classification(
                TutorIntent.OFFENSIVE, "openai/gpt-oss-20b", 80L, null));

    var gate = new TutorIntentGate(classifier, metrics);
    var decision = gate.decide("insulto", TIMEOUT);

    assertThat(decision.blocked()).isNotNull();
    assertThat(decision.blocked().promptVersion()).isEqualTo("intent-v2");
    assertThat(decision.blocked().model()).isEqualTo("openai/gpt-oss-20b");
  }

  @Test
  void legitimateClassificationDoesNotBlockTurn() {
    var classifier = mock(TutorIntentClassifier.class);
    when(classifier.isEnabled()).thenReturn(true);
    when(classifier.classify(anyString(), any()))
        .thenReturn(
            new TutorIntentClassifier.Classification(
                TutorIntent.LEGITIMATE, "typesafe/jev-1.13", 50L, null, "intent-jev-v1"));

    var gate = new TutorIntentGate(classifier, metrics);
    var decision = gate.decide("¿cómo funciona la recursión?", TIMEOUT);

    assertThat(decision.blocked()).isNull();
    assertThat(decision.guard()).isNull();
    assertThat(decision.remaining()).isPositive();
  }
}
