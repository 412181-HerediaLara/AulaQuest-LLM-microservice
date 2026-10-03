package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobsEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GeneratorProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DailyQuota;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequestValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.RetryPolicy;
import java.security.SecureRandom;
import java.util.random.RandomGenerator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Piezas del pedido de generación que viven en el dominio y no son beans por
 * sí mismas. Solo existen con el trabajo de generación encendido.
 */
@Configuration
@GenerationJobsEnabled
public class GenerationJobConfiguration {

  /**
   * Validador del pedido con los límites configurados.
   *
   * @param properties límites del generador
   * @return validador del pedido
   */
  @Bean
  GenerationRequestValidator generationRequestValidator(GeneratorProperties properties) {
    return new GenerationRequestValidator(properties.limits());
  }

  /**
   * Política de reintentos del trabajo.
   *
   * @param properties configuración del trabajo
   * @return política validada
   */
  @Bean
  RetryPolicy generationRetryPolicy(GenerationJobProperties properties) {
    return properties.retryPolicy();
  }

  /**
   * Cupo diario de pedidos por docente y curso-cohorte.
   *
   * @param properties configuración del trabajo
   * @return cupo validado
   */
  @Bean
  DailyQuota generationDailyQuota(GenerationJobProperties properties) {
    return properties.dailyQuota();
  }

  /**
   * Fuente de las semillas del sorteo de fragmentos.
   *
   * @return generador de números aleatorios
   */
  @Bean
  RandomGenerator generationSeeds() {
    return new SecureRandom();
  }
}
