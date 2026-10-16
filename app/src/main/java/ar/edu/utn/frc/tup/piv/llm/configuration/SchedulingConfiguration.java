package ar.edu.utn.frc.tup.piv.llm.configuration;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Configura los jobs periódicos del servicio.
 * Habilitados por defecto en producción. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(
    prefix = "llm.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfiguration {
}
