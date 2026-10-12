package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RubricVersionRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationConfig;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.PromptSources;
import ar.edu.utn.frc.tup.piv.llm.application.worker.DeferredEvaluationRetryWorker.RetryPolicy;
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
   * @param minLeakChars caracteres seguidos de la rúbrica que cuentan como fuga
   * @return la configuración de evaluación agrupada */
  @Bean
  public EvaluationConfig attemptEvaluationConfig(
      @Value("${llm.evaluation.rubric-version-id:10000000-0000-0000-0000-000000000002}")
          UUID rubricVersionIdParam,
      @Value("${llm.evaluation.timeout-ms:8000}") long timeoutMs,
      @Value("${llm.evaluation.retry-after-minutes:30}") long retryAfterMinutes,
      @Value("${llm.evaluation.modular-rubrics.enabled:false}") boolean modularRubricsEnabled,
      @Value("${llm.evaluation.output-guard.min-leak-chars:40}") int minLeakChars) {
    return new EvaluationConfig(
        rubricVersionIdParam,
        Duration.ofMillis(timeoutMs),
        Duration.ofMinutes(retryAfterMinutes),
        modularRubricsEnabled,
        minLeakChars);
  }

  /** @param rubrics repositorio de rúbricas
   * @param skills directivas de las skills activas del curso
   * @return de dónde sale el prompt de sistema del evaluador */
  @Bean
  public PromptSources attemptEvaluationPromptSources(
      RubricVersionRepository rubrics, EvaluatorSkillDirectives skills) {
    return new PromptSources(rubrics, skills);
  }

  /** @param batchSize intentos diferidos que toma cada pasada del worker
   * @param retryAfterMinutes base del backoff, la misma de `SCORE_DEFERRED`
   * @param maxBackoffMinutes tope del backoff entre reintentos
   * @param leaseMinutes cuánto puede estar una fila RUNNING antes de recuperarla
   * @return la política de reintentos de intentos diferidos */
  @Bean
  public RetryPolicy deferredRetryPolicy(
      @Value("${llm.evaluation.deferred-retry.batch-size:10}") int batchSize,
      @Value("${llm.evaluation.retry-after-minutes:30}") long retryAfterMinutes,
      @Value("${llm.evaluation.deferred-retry.max-backoff-minutes:240}") long maxBackoffMinutes,
      @Value("${llm.evaluation.deferred-retry.lease-minutes:10}") long leaseMinutes) {
    return new RetryPolicy(
        batchSize,
        Duration.ofMinutes(retryAfterMinutes),
        Duration.ofMinutes(maxBackoffMinutes),
        Duration.ofMinutes(leaseMinutes));
  }
}
