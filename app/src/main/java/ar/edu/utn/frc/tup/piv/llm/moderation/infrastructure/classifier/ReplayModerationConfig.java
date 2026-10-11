package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Con el perfil moderacion-fake, el router de moderación contesta con las
 * respuestas reales ya grabadas de los 160 casos del corpus, sin llamar a Groq
 * ni a OpenAI: sirve para probar la conexión entre microservicios sin gastar
 * cuota. Ruteo, calibración, idempotencia, cola y outbox son los de producción.
 * Solo se prende al arrancar, con {@code SPRING_PROFILES_ACTIVE}; nunca con
 * usuarios reales. */
@Configuration
@Profile(ReplayModerationConfig.PROFILE)
public class ReplayModerationConfig {

  /** Nombre del perfil de Spring que prende las respuestas grabadas. */
  public static final String PROFILE = "moderacion-fake";

  /** Logger del arranque. */
  private static final Logger LOG = LoggerFactory.getLogger(ReplayModerationConfig.class);

  /** Falla el arranque si falta un archivo de respuestas. No pensado para extensión.
   * @return los dos clasificadores grabados */
  @Bean
  ReplayClassifiers replayClassifiers() {
    return new ReplayClassifiers(
        ReplayAnswers.load(GroqSafeguardAdapter.PROVIDER),
        ReplayAnswers.load(OpenAiModerationAdapter.PROVIDER));
  }

  /** Deja constancia en el log de cada arranque de que las respuestas son grabadas.
   * No pensado para extensión.
   * @return aviso que se emite una vez, con el contexto ya armado */
  @Bean
  SmartInitializingSingleton replayProfileWarning() {
    return () ->
        LOG.warn(
            "PERFIL {} ACTIVO: el moderador contesta con respuestas GRABADAS, no con IA real."
                + " Solo conoce los mensajes del corpus; cualquier otro texto sale ALLOW (BAJA)."
                + " classifier_used muestra ids reales. No usar con usuarios reales.",
            PROFILE);
  }
}
