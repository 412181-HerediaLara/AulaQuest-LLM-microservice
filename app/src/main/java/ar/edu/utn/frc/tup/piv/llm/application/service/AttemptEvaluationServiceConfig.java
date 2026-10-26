package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ApprovedEvaluatorPromptPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveRubricConfigurationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationConfig;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.PromptSources;
import ar.edu.utn.frc.tup.piv.llm.application.worker.DeferredEvaluationRetryWorker.RetryPolicy;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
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
   * @param calibrated rúbrica de la calibración vigente
   * @param fromCalibration si la rúbrica sale de la calibración; apagado, null
   * @param teacherPrompts prompt aprobado; sin bean (flag apagado), no se usa
   * @return de dónde sale el prompt de sistema del evaluador */
  @Bean
  public PromptSources attemptEvaluationPromptSources(
      EffectiveRubricConfigurationPort rubrics,
      EvaluatorSkillDirectives skills,
      CalibratedRubricPort calibrated,
      @Value("${llm.evaluation.rubric-from-calibration.enabled:false}") boolean fromCalibration,
      ObjectProvider<ApprovedEvaluatorPromptPort> teacherPrompts) {
    return new PromptSources(
        rubrics, skills, fromCalibration ? calibrated : null, teacherPrompts.getIfAvailable());
  }

  /** @param batchSize intentos diferidos que toma cada pasada del worker
   * @param leaseMinutes cuánto puede estar una fila RUNNING antes de recuperarla
   * @return la política de reintentos de intentos diferidos */
  @Bean
  public RetryPolicy deferredRetryPolicy(
      @Value("${llm.evaluation.deferred-retry.batch-size:10}") int batchSize,
      @Value("${llm.evaluation.deferred-retry.lease-minutes:10}") long leaseMinutes) {
    return new RetryPolicy(batchSize, Duration.ofMinutes(leaseMinutes));
  }
}
