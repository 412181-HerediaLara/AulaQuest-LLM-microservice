package ar.edu.utn.frc.tup.piv.llm.application.service;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Métricas del chat RAG en {@code /actuator/prometheus} (LLM-EP09-H04,
 * #3962): abstenciones por motivo. Mismo criterio que {@link TutorMetrics}:
 * etiquetas de valores cerrados; la cohorte NO va como etiqueta (cardinalidad
 * sin tope) sino al log, junto con traceparent y X-Request-Id. */
@Component
public final class RagMetrics {
  /** Respuestas del chat RAG que se abstuvieron, por motivo. */
  static final String ABSTENTIONS = "llm.rag.abstentions";

  /** Registro Micrometer, o {@code null} si no hay uno. */
  private final MeterRegistry meters;

  /** Sin registro: no cuenta nada. */
  public RagMetrics() {
    this(null);
  }

  /** @param metersParam registro Micrometer, o {@code null} si no hay uno */
  @Autowired
  public RagMetrics(@Autowired(required = false) MeterRegistry metersParam) {
    this.meters = metersParam;
  }

  /** @param reason motivo de la abstención (una repetición por la misma
   *     Idempotency-Key no se cuenta) */
  public void recordAbstention(AbstentionReason reason) {
    if (meters != null) {
      meters.counter(ABSTENTIONS, "reason", reason.tag()).increment();
    }
  }

  /** Motivo por el que el chat RAG no respondió con el material. */
  public enum AbstentionReason {
    /** No se eligió ninguna fuente autorizada ({@code BLOCKED_NO_SOURCE}). */
    NO_SOURCE,
    /** Los fragmentos recuperados no alcanzan la política de respaldo. */
    INSUFFICIENT_SUPPORT,
    /** La respuesta del modelo citaba una fuente o página no recuperada. */
    INVALID_CITATION;

    /** @return valor de la etiqueta {@code reason} */
    String tag() {
      return name().toLowerCase(Locale.ROOT);
    }
  }
}
