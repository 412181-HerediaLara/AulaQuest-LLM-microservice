package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** El servicio de toxicidad está encendido y con key, pero su URL no es HTTPS
 * (ni HTTP hacia localhost). No se registra, para no mandar la key sin
 * cifrar (ver {@link ToxicityOnnxSettings#isSafeUrl}), y el servicio arranca
 * igual con los demás proveedores: un proveedor opcional mal configurado no
 * puede tumbar el resto. */
@Component
@Profile("!demo")
@ConditionalOnExpression(
    "${llm.moderation.classifiers.onnx-toxicity.enabled:false}"
        + " and '${llm.moderation.classifiers.onnx-toxicity.api-key:}'.trim().length() > 0"
        + " and !T(ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.ToxicityOnnxSettings)"
        + ".isSafeUrl('${llm.moderation.classifiers.onnx-toxicity.base-url:}')")
public class ToxicityOnnxUnsafeUrlWarning {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ToxicityOnnxUnsafeUrlWarning.class);

  /** Avisa al arrancar; nunca registra la key ni la URL. */
  public ToxicityOnnxUnsafeUrlWarning() {
    LOG.warn(
        "El servicio de toxicidad ONNX está encendido pero su URL"
            + " (llm.moderation.classifiers.onnx-toxicity.base-url) falta o no es HTTPS:"
            + " no se registra y el Round Robin sigue sin él.");
  }
}
