package ar.edu.utn.frc.tup.piv.llm.shadow.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Ensambla los umbrales configurables de {@link ShadowEvaluationRunner} desde
 * propiedades de la aplicación. */
@Configuration
public class ShadowEvaluationConfig {

  /** @param timeoutMs timeout, en ms, para cada evaluación individual
   * @param maxMae MAE máximo aceptado para recomendar avanzar a calibración
   * @param maxAbsBias sesgo absoluto máximo aceptado para recomendar avanzar
   * @param maxFailedShare proporción máxima de casos fallidos aceptada
   * @return los umbrales configurados para el runner de shadow evaluation */
  @Bean
  public ShadowEvaluationRunner.Thresholds shadowEvaluationThresholds(
      @Value("${llm.shadow.evaluation-timeout-ms:8000}") long timeoutMs,
      @Value("${llm.shadow.max-mae:5}") double maxMae,
      @Value("${llm.shadow.max-abs-bias:3}") double maxAbsBias,
      @Value("${llm.shadow.max-failed-share:0.2}") double maxFailedShare) {
    return new ShadowEvaluationRunner.Thresholds(timeoutMs, maxMae, maxAbsBias, maxFailedShare);
  }
}
