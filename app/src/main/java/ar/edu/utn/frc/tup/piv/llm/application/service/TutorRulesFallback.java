package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.rules.RulesTutor;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Tutor sin IA como modo degradado: cuando el modelo no responde, elige
 * una pregunta guía del catálogo en lugar del aviso de no disponible.
 * Apagado por defecto; apagado, el tutor se comporta como antes. */
@Component
public class TutorRulesFallback {
  /** Elige la pregunta del catálogo. */
  private final RulesTutor tutor = new RulesTutor();
  /** Si el modo degradado está encendido. */
  private final boolean enabled;

  /** @param enabledParam enciende el modo degradado */
  public TutorRulesFallback(
      @Value("${llm.tutor.rules-fallback.enabled:false}") boolean enabledParam) {
    this.enabled = enabledParam;
  }

  /** @return un modo degradado apagado */
  public static TutorRulesFallback disabled() {
    return new TutorRulesFallback(false);
  }

  /** @param fallback modo degradado, o {@code null}
   * @return el mismo, o uno apagado si no había */
  static TutorRulesFallback orDisabled(TutorRulesFallback fallback) {
    return fallback != null ? fallback : disabled();
  }

  /** @param message mensaje del alumno
   * @param riskLevel nivel de riesgo del desafío
   * @param reference solución de referencia, o {@code null}
   * @param recent mensajes recientes de la conversación, en orden; se leen
   *     solo con el modo encendido
   * @return la pregunta guía, o vacío si el modo está apagado */
  public Optional<String> reply(
      String message, String riskLevel, String reference, Supplier<List<Message>> recent) {
    if (!enabled) {
      return Optional.empty();
    }
    List<String> previous =
        recent.get().stream()
            .filter(m -> Message.ROL_TUTOR.equals(m.rol()))
            .filter(m -> Message.ORIGEN_REGLAS.equals(m.origen()))
            .map(Message::contenido)
            .toList();
    return Optional.of(
        tutor.answer(new RulesTutor.Turn(message, riskLevel, reference, previous)).text());
  }
}
