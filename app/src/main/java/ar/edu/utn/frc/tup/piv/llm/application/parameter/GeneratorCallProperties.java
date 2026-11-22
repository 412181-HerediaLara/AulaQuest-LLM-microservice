package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Espera máxima de cada llamada del generador del asistente del evaluador
 * (`llm.generator`).
 * @param callTimeout espera por llamada, de 10 s a 10 min (por defecto 2 min) */
@ConfigurationProperties(prefix = "llm.generator")
public record GeneratorCallProperties(@DefaultValue("PT2M") Duration callTimeout) {
  /** Espera por defecto. */
  public static final Duration DEFAULT_TIMEOUT = Duration.ofMinutes(2);
  /** Espera mínima permitida. */
  public static final Duration MIN_TIMEOUT = Duration.ofSeconds(10);
  /** Espera máxima permitida. */
  public static final Duration MAX_TIMEOUT = Duration.ofMinutes(10);

  /** Rechaza esperas fuera de 10 s a 10 min. */
  public GeneratorCallProperties {
    if (callTimeout == null || callTimeout.compareTo(MIN_TIMEOUT) < 0 || callTimeout.compareTo(MAX_TIMEOUT) > 0) {
      throw new IllegalArgumentException("llm.generator.call-timeout debe estar entre 10 s y 10 min");
    }
  }

  /** @return propiedades con la espera por defecto */
  public static GeneratorCallProperties defaults() {
    return new GeneratorCallProperties(DEFAULT_TIMEOUT);
  }
}
