package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Métricas del disyuntor anti-bucle del @agente en {@code /actuator/prometheus}
 * (LLM-S18-H02, #4058). Se etiquetan por curso para ver en qué cursos hay bots
 * en bucle; nunca por hilo, alumno ni texto (cardinalidad y privacidad). */
@Component
public final class AgentLoopMetrics {

  /** Veces que un hilo abrió el circuito por posible bucle. */
  static final String LOOP_SUSPECTED = "llm.agent.loop.suspected";
  /** Menciones rechazadas porque el hilo ya estaba pausado. */
  static final String LOOP_REJECTED = "llm.agent.loop.rejected";
  /** Etiqueta con el curso-cohorte de la mención. */
  static final String COURSE_TAG = "course_cohort_id";
  /** Valor de la etiqueta cuando la mención no trae curso. */
  static final String UNKNOWN_COURSE = "unknown";

  /** Registro Micrometer, o {@code null} si no hay uno. */
  private final MeterRegistry meters;

  /** Sin registro: no cuenta nada. */
  public AgentLoopMetrics() {
    this(null);
  }

  /** @param metersParam registro Micrometer, o {@code null} si no hay uno */
  @Autowired
  public AgentLoopMetrics(@Autowired(required = false) MeterRegistry metersParam) {
    this.meters = metersParam;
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
      String course =
          courseCohortId == null || courseCohortId.isBlank() ? UNKNOWN_COURSE : courseCohortId.trim();
      meters.counter(name, COURSE_TAG, course).increment();
    }
  }
}
