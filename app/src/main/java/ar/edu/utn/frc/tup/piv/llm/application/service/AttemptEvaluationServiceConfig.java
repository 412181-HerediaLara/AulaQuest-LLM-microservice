package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationConfig;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Arma {@link EvaluationConfig} a partir de las propiedades configurables. */
@Configuration
public class AttemptEvaluationServiceConfig {

  /** @param rubricVersionIdParam versión de rúbrica configurada a usar
   * @param timeoutMs timeout de invocación al modelo, en milisegundos
   * @param retryAfterMinutes minutos sugeridos de reintento
   * @param modularRubricsEnabled si se evalúa con rúbricas modulares
   * @return la configuración de evaluación agrupada */
  @Bean
  public EvaluationConfig attemptEvaluationConfig(
      @Value("${llm.evaluation.rubric-version-id:10000000-0000-0000-0000-000000000002}")
          UUID rubricVersionIdParam,
      @Value("${llm.evaluation.timeout-ms:8000}") long timeoutMs,
      @Value("${llm.evaluation.retry-after-minutes:30}") long retryAfterMinutes,
      @Value("${llm.evaluation.modular-rubrics.enabled:false}") boolean modularRubricsEnabled) {
    return new EvaluationConfig(
        rubricVersionIdParam,
        Duration.ofMillis(timeoutMs),
        Duration.ofMinutes(retryAfterMinutes),
        modularRubricsEnabled);
  }
}
