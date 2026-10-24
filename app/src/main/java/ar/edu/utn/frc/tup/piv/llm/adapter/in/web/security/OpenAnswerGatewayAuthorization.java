package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerCorrectionEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerProperties;
import org.springframework.stereotype.Component;

/** Autoriza el corrector de preguntas abiertas. La corrección, solo el
 * servicio de Tema 04 con su scope, sin identidad delegada porque no actúa
 * en nombre de una persona. El catálogo de rúbricas, un docente. */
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

  /** Catálogo de rúbricas predefinidas: usuario con rol docente o ADMIN.
   * @return el docente que llama
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     401 sin usuario, 403 sin rol docente */
  public CallerIdentity requireTeacher() {
    return HumanPrincipalSupport.requireUserWithRole(
        "GESTOR", "PROFESSOR", "PROFESSOR_READ_ONLY", "TEACHER", "DOCENTE", "ADMIN");
  }
}
