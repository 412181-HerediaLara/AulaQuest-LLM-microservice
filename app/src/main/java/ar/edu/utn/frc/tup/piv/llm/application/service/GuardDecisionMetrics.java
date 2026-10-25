package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;
import org.springframework.lang.Nullable;

/** Decisiones del guard por categorías cerradas, sin ids de curso o usuario. */
@Component
public class GuardDecisionMetrics {
  /** Registro de métricas; ausente cuando la observabilidad no está configurada. */
  private final MeterRegistry meters;

  /** @param metersParam registro de métricas */
  public GuardDecisionMetrics(@Nullable MeterRegistry metersParam) {
    this.meters = metersParam;
  }

  /** @param mode estado de IA resuelto
   * @param capability capacidad funcional
   * @param decision resultado categórico */
  public void record(CourseAiMode mode, String capability, String decision) {
    if (meters != null) {
      meters.counter("llm.guard.decision", "mode", mode.name(),
          "capability", capability, "decision", decision).increment();
    }
  }
}
