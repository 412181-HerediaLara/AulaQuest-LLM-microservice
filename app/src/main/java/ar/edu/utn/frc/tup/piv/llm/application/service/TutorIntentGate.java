package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.TutorMetrics.Guardrail;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InputGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.TutorIntent;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** Capa 4 dentro de una interacción: clasifica el mensaje, cuenta el resultado
 * y resuelve si se corta con un aviso fijo o cuánto tiempo le queda al modelo
 * del tutor. También arma los mensajes que se guardan de un turno cortado. */
@SuppressWarnings("PMD.CommentSize")
final class TutorIntentGate {
  /** Plazo mínimo del modelo si el clasificador consumió todo el tiempo. */
  private static final Duration MIN_TIMEOUT = Duration.ofMillis(1);

  /** Clasificador de intención; apagado si no se inyectó uno. */
  private final TutorIntentClassifier classifier;
  /** Métricas del tutor. */
  private final TutorMetrics metrics;

  /** @param classifierParam clasificador, o {@code null} para dejarlo apagado
   * @param metricsParam métricas del tutor */
  TutorIntentGate(TutorIntentClassifier classifierParam, TutorMetrics metricsParam) {
    this.classifier =
        classifierParam != null ? classifierParam : TutorIntentClassifier.disabled();
    this.metrics = metricsParam;
  }

  /** @param message mensaje del alumno
   * @param timeout plazo total para responderle
   * @return el corte, si lo hay, y el plazo que le queda al modelo del tutor */
  Decision decide(String message, Duration timeout) {
    return decide(message, timeout, "es");
  }

  /** @param message mensaje del alumno
   * @param timeout plazo total para responderle
   * @param language idioma de la plataforma ("es" o "en")
   * @return el corte en el idioma indicado, si lo hay, y el plazo restante */
  Decision decide(String message, Duration timeout, String language) {
    return decide(message, timeout, language, false);
  }

  /** @param message mensaje del alumno
   * @param timeout plazo total para responderle
   * @param language idioma de la plataforma ("es", "en" o "pt")
   * @param solutionRequestsAllowed whether {@code asks_solution} stops being a reason to cut: the
   *     student is climbing the hint ladder or the level answers with code. The label is still counted
   * @return el corte en el idioma indicado, si lo hay, y el plazo restante */
  Decision decide(String message, Duration timeout, String language, boolean solutionRequestsAllowed) {
    var classification = classifier.classify(message, timeout);
    if (classifier.isEnabled()) {
      metrics.recordIntent(classification.intent());
      metrics.recordIntentFailure(classification.failure());
    }
    Duration left = timeout.minusMillis(classification.latencyMs());
    Duration remaining = left.isPositive() ? left : MIN_TIMEOUT;
    boolean passesAsHintRequest = solutionRequestsAllowed && classification.intent() == TutorIntent.ASKS_SOLUTION;
    if (!classification.blocks() || passesAsHintRequest) {
      return new Decision(null, null, remaining);
    }
    var intent = classification.intent();
    String promptVersion =
        classification.promptVersion() != null
            ? classification.promptVersion()
            : classifier.promptVersion();
    var blocked =
        new Blocked(
            intent.notice(language),
            intent.incident(),
            classification.model(),
            promptVersion,
            classification.latencyMs());
    return new Decision(blocked, Guardrail.forIntent(intent), remaining);
  }

  /** Lo que resolvió la capa 4 para un mensaje.
   * @param blocked aviso fijo, o {@code null} si el mensaje sigue al tutor
   * @param guard guardarraíl que cortó, o {@code null} si no hubo corte
   * @param remaining plazo que le queda al modelo del tutor */
  record Decision(Blocked blocked, Guardrail guard, Duration remaining) {
    boolean blocks(TutorMaterialLookup.Awaited found) {
      return blocked != null && (found == null || found.result().fragments().isEmpty());
    }
  }

  /** Aviso fijo que reemplaza la llamada al modelo del tutor.
   * @param notice texto que ve el alumno
   * @param incident motivo de incidente guardado con los dos mensajes
   * @param model modelo que decidió el corte, si hubo uno
   * @param promptVersion versión del prompt que decidió el corte
   * @param latencyMs tiempo que tardó la decisión */
  record Blocked(
      String notice, String incident, String model, String promptVersion, long latencyMs) {

    /** @param language idioma de la respuesta ("es" o "en")
     * @return el corte del guardarraíl de entrada (capa 1) en el idioma indicado */
    static Blocked jailbreak(String language) {
      return new Blocked(InputGuard.safeRedirect(language), Message.INCIDENTE_JAILBREAK, null, null, 0L);
    }

    /** Origen "guardrail_input": no entran al historial ni al tope por desafío.
     * @param conversationId conversación del turno
     * @param studentMessage mensaje del alumno
     * @param attemptId intento relacionado
     * @param traceId traza de la solicitud
     * @return el mensaje del alumno y el aviso del tutor, listos para guardar */
    List<Message> messages(
        UUID conversationId, String studentMessage, UUID attemptId, String traceId) {
      Message student =
          new Message(
              new Message.Core(
                  UUID.randomUUID(),
                  conversationId,
                  Message.ROL_ALUMNO,
                  studentMessage,
                  OffsetDateTime.now()),
              new Message.Audit(attemptId, traceId, Message.ORIGEN_GUARDARRAIL_ENTRADA),
              new Message.Execution(null, null, 0L, incident));
      Message tutor =
          Message.deTutor(
              conversationId,
              notice,
              Message.ORIGEN_GUARDARRAIL_ENTRADA,
              new Message.AuditMetadata(
                  attemptId, traceId, model, promptVersion, latencyMs, incident));
      return List.of(student, tutor);
    }
  }
}
