package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewStatus;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Métricas de la revisión del borrador (EP-11·H03·T5) en
 * {@code /actuator/prometheus}: decisiones de aprobado y descartado por
 * pregunta. Sin etiquetas con el docente ni con el contenido de la pregunta.
 */
@Component
public final class GeneratorReviewMetrics {

  /** Decisiones de revisión por pregunta, por estado. */
  static final String DECISIONS = "llm.generator.review.decisions";

  /** Registro Micrometer, o {@code null} si no hay uno. */
  private final MeterRegistry meters;

  /** Sin registro: no cuenta nada. */
  public GeneratorReviewMetrics() {
    this(null);
  }

  /** @param metersParam registro Micrometer, o {@code null} si no hay uno */
  @Autowired
  public GeneratorReviewMetrics(@Autowired(required = false) MeterRegistry metersParam) {
    this.meters = metersParam;
  }

  /** @param status estado con el que quedó la pregunta; PENDING no cuenta */
  public void recordDecision(ReviewStatus status) {
    if (meters == null) {
      return;
    }
    if (status == ReviewStatus.APPROVED || status == ReviewStatus.DISCARDED) {
      meters
          .counter(DECISIONS, "review_status", status.name().toLowerCase(Locale.ROOT))
          .increment();
    }
  }
}
