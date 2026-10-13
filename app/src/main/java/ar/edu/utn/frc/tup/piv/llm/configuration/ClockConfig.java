package ar.edu.utn.frc.tup.piv.llm.configuration;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Reloj único del servicio, inyectable para que los cálculos dependientes de
 * la hora (p. ej. el Retry-After de la cuota diaria) sean testeables. */
@Configuration
public class ClockConfig {

  /** @return reloj del sistema en UTC */
  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }
}
