package ar.edu.utn.frc.tup.piv.llm.configuration;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Parámetros de ejecución en tiempo de corrida para invocaciones a proveedores
 * LLM.
 *
 * @param defaultMaxOutputTokens cantidad de tokens de salida por omisión si la
 * función o despliegue no la especifican; debe ser al menos 1
 */
@Validated
@ConfigurationProperties(prefix = "llm.providers.runtime")
public record ProviderRuntimeProperties(
    @DefaultValue("512") @Min(1) int defaultMaxOutputTokens
) {
  /** Valor de respaldo para tokens de salida por omisión sin propiedades. */
  public static final int FALLBACK_DEFAULT_MAX_OUTPUT_TOKENS = 512;
}
