package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Métricas de los pedidos de generación rechazados (EP-11·H09·T5): un
 * contador por motivo en {@code /actuator/prometheus}. Sin etiquetas con el
 * texto del docente ni con el curso-cohorte.
 */
@Component
public final class GeneratorRequestMetrics {

  /** Pedidos de generación rechazados, por motivo. */
  static final String REJECTIONS = "llm.generator.request.rejections";

  /** Motivo: el texto del docente traía contenido no permitido. */
  public static final String UNTRUSTED_TEXT = "untrusted_text";

  /** Motivo: el pedido incumplió otra regla de validación. */
  public static final String VALIDATION = "validation";

  /** Registro Micrometer, o {@code null} si no hay uno. */
  private final MeterRegistry meters;

  /** Sin registro: no cuenta nada. */
  public GeneratorRequestMetrics() {
    this(null);
  }

  /** @param metersParam registro Micrometer, o {@code null} si no hay uno */
  @Autowired
  public GeneratorRequestMetrics(@Autowired(required = false) MeterRegistry metersParam) {
    this.meters = metersParam;
  }

  /** @param reason motivo del rechazo: {@link #UNTRUSTED_TEXT} o {@link #VALIDATION} */
  public void recordRejection(String reason) {
    if (meters == null) {
      return;
    }
    meters.counter(REJECTIONS, "reason", reason).increment();
  }
}
