package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Métricas del @agente en {@code /actuator/prometheus}: menciones recibidas y
 * su resultado (#4051) y el disyuntor anti-bucle (#4058). Etiquetadas por
 * curso, nunca por hilo, alumno ni texto (cardinalidad y privacidad). */
@Component
public final class AgentMentionMetrics {

  /** Menciones que llegaron al endpoint con un cuerpo válido. */
  static final String RECEIVED = "llm.agent.mentions.received";
  /** Menciones procesadas, por resultado. */
  static final String OUTCOMES = "llm.agent.mentions";
  /** Etiqueta con el resultado de la mención. */
  static final String OUTCOME_TAG = "outcome";
  /** Veces que un hilo abrió el circuito por posible bucle. */
  static final String LOOP_SUSPECTED = "llm.agent.loop.suspected";
  /** Menciones rechazadas porque el hilo ya estaba pausado. */
  static final String LOOP_REJECTED = "llm.agent.loop.rejected";
  /** Etiqueta con el curso-cohorte de la mención. */
  static final String COURSE_TAG = "course_cohort_id";
  /** Valor de la etiqueta cuando la mención no trae curso o no es un UUID. */
  static final String UNKNOWN_COURSE = "unknown";
  /** UUID canónico (8-4-4-4-12 hex): lo demás no abre series nuevas (#6685). */
  private static final Pattern CANONICAL_UUID =
      Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");

  /** Registro Micrometer, o {@code null} si no hay uno. */
  private final MeterRegistry meters;

  /** Sin registro: no cuenta nada. */
  public AgentMentionMetrics() {
    this(null);
  }

  /** @param metersParam registro Micrometer, o {@code null} si no hay uno */
  @Autowired
  public AgentMentionMetrics(@Autowired(required = false) MeterRegistry metersParam) {
    this.meters = metersParam;
  }

  /** @param courseCohortId curso-cohorte de la mención recibida */
  public void recordReceived(String courseCohortId) {
    increment(RECEIVED, courseCohortId);
  }

  /** @param outcome resultado de la mención
   * @param courseCohortId curso-cohorte de la mención */
  public void recordOutcome(Outcome outcome, String courseCohortId) {
    if (meters != null) {
      meters.counter(OUTCOMES, OUTCOME_TAG, outcome.tag(), COURSE_TAG, course(courseCohortId))
          .increment();
    }
  }

  /** @param courseCohortId curso-cohorte del hilo que abrió el circuito */
  public void recordLoopSuspected(String courseCohortId) {
    increment(LOOP_SUSPECTED, courseCohortId);
  }

  /** @param courseCohortId curso-cohorte del hilo pausado */
  public void recordLoopRejected(String courseCohortId) {
    increment(LOOP_REJECTED, courseCohortId);
  }

  private void increment(String name, String courseCohortId) {
    if (meters != null) {
      meters.counter(name, COURSE_TAG, course(courseCohortId)).increment();
    }
  }

  /** El curso llega del cuerpo del pedido: sin validar, cada valor distinto
   * sería una serie nueva en Prometheus. Se acepta solo un UUID canónico,
   * en minúsculas, y todo lo demás se agrupa en {@link #UNKNOWN_COURSE}.
   * @param courseCohortId curso-cohorte tal como llegó, o {@code null}
   * @return valor seguro para la etiqueta {@code course_cohort_id} */
  static String course(String courseCohortId) {
    if (courseCohortId == null) {
      return UNKNOWN_COURSE;
    }
    String trimmed = courseCohortId.trim();
    return CANONICAL_UUID.matcher(trimmed).matches()
        ? trimmed.toLowerCase(Locale.ROOT)
        : UNKNOWN_COURSE;
  }

  /** Resultado de una mención (valores cerrados para la etiqueta). */
  public enum Outcome {
    /** Respondida con fuentes y aprobada por moderación. */
    ANSWERED,
    /** Abstención por respaldo insuficiente, sin invocar al modelo. */
    ABSTAINED,
    /** La moderación bloqueó la respuesta generada. */
    MODERATION_BLOCKED,
    /** La moderación no decidió (PENDING) y la respuesta quedó retenida. */
    MODERATION_HELD,
    /** Cuota diaria agotada (429). */
    QUOTA_EXCEEDED,
    /** Un guardarraíl de entrada cortó la mención (400). */
    GUARDRAIL_BLOCKED,
    /** Descartada por rol del remitente (bot, system, desconocido). */
    DROPPED_ROLE,
    /** Ignorada porque el curso no tiene el agente habilitado (#4050). */
    COURSE_DISABLED,
    /** Abrió el disyuntor anti-bucle (solo para el registro, #4049; el
     * contador propio es {@code llm.agent.loop.suspected}). */
    LOOP_SUSPECTED;

    /** @return valor de la etiqueta {@code outcome} */
    String tag() {
      return name().toLowerCase(Locale.ROOT);
    }
  }
}
