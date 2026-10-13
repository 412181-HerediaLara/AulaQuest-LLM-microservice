package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** EP-08 / H04-07: el safeguard está encendido pero sin API key. No se registra
 * (ver {@link GroqSafeguardAdapter}) y el servicio arranca igual con los demás
 * proveedores; este aviso deja el motivo en el log. */
@Component
@Profile("!demo")
@ConditionalOnExpression(
    "${llm.moderation.classifiers.llama-guard.enabled:false}"
        + " and '${llm.moderation.classifiers.llama-guard.api-key:}'.trim().length() == 0")
public class GroqSafeguardMissingKeyWarning {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(GroqSafeguardMissingKeyWarning.class);

  /** Avisa al arrancar; nunca registra la key. */
  public GroqSafeguardMissingKeyWarning() {
    LOG.warn(
        "El safeguard de Groq está encendido pero falta la API key"
            + " (llm.moderation.classifiers.llama-guard.api-key): no se registra"
            + " y el Round Robin sigue sin él.");
  }
}
