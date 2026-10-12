package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.ActivePolicyReloader;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.CompletionRates;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationSeverityCalibrationService;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ReloadableSeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ActivePolicyPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Arma el recargador que mantiene la política de esta instancia igual a la
 * activa en la base (MOD-H10a). */
@Configuration
public class ModerationPolicyConfig {

  /** No pensado para extensión.
   * @param source versión activa de la base
   * @param policy política que ven el router y el calibrador
   * @return el recargador de la política activa */
  @Bean
  public ActivePolicyReloader activePolicyReloader(
      ActivePolicyPort source, ReloadableSeverityClassifier policy) {
    return new ActivePolicyReloader(source, policy);
  }

  /** No pensado para extensión.
   * @param properties ritmo configurado por proveedor
   * @return el ritmo con el que se completan las respuestas */
  @Bean
  public CompletionRates completionRates(ModerationCompletionProperties properties) {
    return new CompletionRates(properties.getCallsPerMinute());
  }

  /** No pensado para extensión.
   * @param policy política vigente, con la que se compara lo que se calibra
   * @return el calibrador de la severidad de moderación */
  @Bean
  public ModerationSeverityCalibrationService severityCalibration(
      ReloadableSeverityClassifier policy) {
    return new ModerationSeverityCalibrationService(policy);
  }
}
