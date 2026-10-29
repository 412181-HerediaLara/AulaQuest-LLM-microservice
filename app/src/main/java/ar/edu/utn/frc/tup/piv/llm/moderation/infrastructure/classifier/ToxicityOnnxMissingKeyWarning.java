package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** El servicio de toxicidad está encendido pero sin API key. No se registra (ver
 * {@link ToxicityOnnxAdapter}) y el servicio arranca igual con los demás
 * proveedores; este aviso deja el motivo en el log. */
@Component
@Profile("!demo")
@ConditionalOnExpression(
    "${llm.moderation.classifiers.onnx-toxicity.enabled:false}"
        + " and '${llm.moderation.classifiers.onnx-toxicity.api-key:}'.trim().length() == 0")
public class ToxicityOnnxMissingKeyWarning {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ToxicityOnnxMissingKeyWarning.class);

  /** Avisa al arrancar; nunca registra la key. */
  public ToxicityOnnxMissingKeyWarning() {
    LOG.warn(
        "El servicio de toxicidad ONNX está encendido pero falta la API key"
            + " (llm.moderation.classifiers.onnx-toxicity.api-key): no se registra"
            + " y el Round Robin sigue sin él.");
  }
}
