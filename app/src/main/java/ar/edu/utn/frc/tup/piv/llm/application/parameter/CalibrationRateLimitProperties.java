package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Reintentos ante límite de tasa del proveedor en una corrida de calibración
 * (`llm.calibrations.rate-limit`).
 * @param maxRetries reintentos por caso; 0 los desactiva
 * @param firstWaitMs primera espera entre reintentos, en milisegundos; se duplica en cada reintento */
@ConfigurationProperties(prefix = "llm.calibrations.rate-limit")
public record CalibrationRateLimitProperties(
    @DefaultValue("3") int maxRetries,
    @DefaultValue("2000") long firstWaitMs) {
}
