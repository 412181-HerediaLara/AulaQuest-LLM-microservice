package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationClassifierCandidate;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.GroqLlamaGuardAdapter;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.OpenAiModerationAdapter;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.resilience.BreakerWrappedClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.resilience.ModerationProviderResilience;
import java.util.List;
import java.util.Locale;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Arma el Round Robin (H04-03) con los clasificadores disponibles, cada uno
 * envuelto en su breaker (H04-04). El id de proveedor es el que reporta el
 * adapter, para que coincida con las claves de severidad y de breaker. */
@Configuration
public class ModerationRoundRobinConfig {

  /** No pensado para extensión.
   * @param classifiers clasificadores registrados
   * @param resilience breakers y timeouts por proveedor
   * @return router Round Robin */
  @Bean
  public RoundRobinModerationRouter moderationRouter(
      List<ModerationClassifierPort> classifiers, ModerationProviderResilience resilience) {
    List<ModerationClassifierCandidate> candidates =
        classifiers.stream()
            .map(
                c ->
                    new ModerationClassifierCandidate(
                        providerOf(c), new BreakerWrappedClassifier(providerOf(c), c, resilience)))
            .toList();
    return new RoundRobinModerationRouter(candidates, resilience);
  }

  /** @param classifier clasificador
   * @return id de su proveedor, o su nombre de clase si es desconocido */
  static String providerOf(ModerationClassifierPort classifier) {
    if (classifier instanceof GroqLlamaGuardAdapter) {
      return GroqLlamaGuardAdapter.PROVIDER;
    }
    if (classifier instanceof OpenAiModerationAdapter) {
      return OpenAiModerationAdapter.PROVIDER;
    }
    return classifier.getClass().getSimpleName().toLowerCase(Locale.ROOT);
  }
}
