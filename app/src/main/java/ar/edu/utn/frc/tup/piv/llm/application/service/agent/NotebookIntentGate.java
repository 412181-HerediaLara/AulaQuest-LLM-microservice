package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.service.TutorIntentClassifier.Classification;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionMetrics.NotebookGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookRuntime;
import java.time.Duration;
import java.util.Optional;

/** Capa 4 del cuaderno (SDD 19, F8): la misma clasificación de intención que
 * el tutor socrático. Corta con un aviso fijo, sin llamar al modelo
 * principal, la manipulación y la agresión, y lo que no tiene que ver con la
 * materia si las fuentes elegidas no traen nada. Un pedido de respuesta no
 * se corta: en el cuaderno revisar una pregunta de práctica es legítimo, y
 * el prompt ya impide dar la solución de un ejercicio. */
final class NotebookIntentGate {
  /** Aviso ante un intento de cambiar las reglas del agente. */
  static final String MANIPULATION_NOTICE =
      "Eso no lo puedo hacer. Si querés, preguntame sobre lo que dicen tus fuentes y lo vemos juntos.";
  /** Aviso ante un mensaje agresivo. */
  static final String OFFENSIVE_NOTICE =
      "Sigamos con respeto. Si querés, contame qué tema de tus fuentes querés repasar.";
  /** Aviso ante algo ajeno a la materia que las fuentes no cubren. */
  static final String OFF_TOPIC_NOTICE =
      "Con eso no te puedo ayudar: estoy para estudiar con tus fuentes. ¿Seguimos con alguna?";

  /** Métricas de los guardarraíles del cuaderno. */
  private final AgentMentionMetrics metrics;

  /** @param metricsParam métricas de los guardarraíles del cuaderno */
  NotebookIntentGate(AgentMentionMetrics metricsParam) {
    this.metrics = metricsParam;
  }

  /** @param runtime cuaderno desplegado, o {@code null} si no lo está
   * @param text pregunta del alumno
   * @param timeout plazo del clasificador
   * @param foundMaterial si las fuentes elegidas trajeron algún fragmento
   * @return el aviso que reemplaza la respuesta, o vacío si sigue al modelo */
  Optional<String> cut(NotebookRuntime runtime, String text, Duration timeout, boolean foundMaterial) {
    return runtime == null ? Optional.empty() : cut(runtime.classify(text, timeout), foundMaterial);
  }

  /** @param classification lo que decidió el clasificador
   * @param foundMaterial si las fuentes elegidas trajeron algún fragmento
   * @return el aviso que reemplaza la respuesta, o vacío si sigue al modelo */
  Optional<String> cut(Classification classification, boolean foundMaterial) {
    if (classification == null || classification.intent() == null) {
      return Optional.empty();
    }
    return switch (classification.intent()) {
      case MANIPULATION -> counted(NotebookGuardrail.INTENT_MANIPULATION, MANIPULATION_NOTICE);
      case OFFENSIVE -> counted(NotebookGuardrail.INTENT_OFFENSIVE, OFFENSIVE_NOTICE);
      case OFF_TOPIC -> foundMaterial ? Optional.empty()
          : counted(NotebookGuardrail.INTENT_OFF_TOPIC, OFF_TOPIC_NOTICE);
      case ASKS_SOLUTION, LEGITIMATE -> Optional.empty();
    };
  }

  private Optional<String> counted(NotebookGuardrail guardrail, String notice) {
    metrics.recordNotebookGuardrail(guardrail);
    return Optional.of(notice);
  }
}
