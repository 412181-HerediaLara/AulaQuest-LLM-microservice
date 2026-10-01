package ar.edu.utn.frc.tup.piv.llm.application.service;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Métricas del tutor en {@code /actuator/prometheus}: consultas por resultado
 * y cortes de los guardarraíles. Las etiquetas tienen valores cerrados: nunca
 * llevan el alumno ni el texto del mensaje o de la respuesta. */
@Component
public final class TutorMetrics {

  /** Consultas al tutor, por resultado. */
  static final String INTERACTIONS = "llm.tutor.interactions";
  /** Veces que un guardarraíl cortó o reemplazó una consulta. */
  static final String GUARDRAILS = "llm.tutor.guardrails";

  /** Registro Micrometer, o {@code null} si no hay uno. */
  private final MeterRegistry meters;

  /** Sin registro: no cuenta nada. */
  public TutorMetrics() {
    this(null);
  }

  /** @param metersParam registro Micrometer, o {@code null} si no hay uno */
  @Autowired
  public TutorMetrics(@Autowired(required = false) MeterRegistry metersParam) {
    this.meters = metersParam;
  }

  /** @param outcome resultado de una consulta procesada (una repetición por
   *     la misma Idempotency-Key no se cuenta) */
  public void recordOutcome(Outcome outcome) {
    if (meters != null) {
      meters.counter(INTERACTIONS, "outcome", outcome.tag()).increment();
    }
  }

  /** @param guardrail guardarraíl que cortó o reemplazó la consulta */
  public void recordGuardrail(Guardrail guardrail) {
    if (meters != null) {
      meters
          .counter(GUARDRAILS, "layer", guardrail.layer(), "reason", guardrail.reason())
          .increment();
    }
  }

  /** Resultado de una consulta. "blocked" es un corte de guardarraíl: para el
   * contrato HTTP la respuesta sigue siendo {@code state: completed}. */
  public enum Outcome {
    /** El modelo respondió y la respuesta llegó al alumno. */
    ANSWERED,
    /** Un guardarraíl cortó el mensaje o reemplazó la respuesta. */
    BLOCKED,
    /** El modelo no pudo responder ({@code state: unavailable}). */
    UNAVAILABLE;

    /** @return valor de la etiqueta {@code outcome} */
    String tag() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  /** Guardarraíl que actuó, con su capa y su motivo. */
  public enum Guardrail {
    /** Capa 1: el mensaje del alumno es sospechoso. */
    INPUT_SUSPICIOUS("input", "suspicious"),
    /** Capa 6: la respuesta contiene la solución esperada. */
    OUTPUT_SOLUTION("output", "solution"),
    /** Capa 6: la respuesta tiene forma de código. */
    OUTPUT_CODE("output", "code");

    /** Valor de la etiqueta {@code layer}. */
    private final String layerTag;
    /** Valor de la etiqueta {@code reason}. */
    private final String reasonTag;

    Guardrail(String layerParam, String reasonParam) {
      this.layerTag = layerParam;
      this.reasonTag = reasonParam;
    }

    /** @return valor de la etiqueta {@code layer} */
    String layer() {
      return layerTag;
    }

    /** @return valor de la etiqueta {@code reason} */
    String reason() {
      return reasonTag;
    }
  }
}
