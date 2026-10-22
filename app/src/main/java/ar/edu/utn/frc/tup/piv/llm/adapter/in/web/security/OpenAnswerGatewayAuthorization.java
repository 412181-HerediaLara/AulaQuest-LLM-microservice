package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerCorrectionEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerProperties;
import org.springframework.stereotype.Component;

/** Autoriza el corrector de preguntas abiertas: solo el servicio de Tema 04
 * con su scope. El pedido no actúa en nombre de una persona, así que no
 * exige identidad delegada. */
@Component
@OpenAnswerCorrectionEnabled
public class OpenAnswerGatewayAuthorization {

  /** Servicio confiable y scope requerido. */
  private final OpenAnswerProperties properties;

  /** @param propertiesParam configuración del corrector */
  public OpenAnswerGatewayAuthorization(OpenAnswerProperties propertiesParam) {
    this.properties = propertiesParam;
  }

  /** Valida servicio y scope.
   * @return el servicio que llama
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     401 sin permiso */
  public CallerIdentity require() {
    return GatewayIdentitySupport.requireServiceOnly(
        properties.trustedService(), properties.requiredScope());
  }
}
