package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseServiceTokenProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Token Bearer M2M para Courses: el estático si está configurado y, si no,
 * uno renovable por client_credentials, con la misma regla que
 * {@link GatewayCoursesMembershipClient}. */
@Component
public class CourseServiceBearerToken {

  /** Token de servicio M2M estático; vacío si no se configuró. */
  private final String serviceToken;

  /** Emisor de tokens renovables, o {@code null} si no hay. */
  private final CourseServiceTokenProvider tokenProvider;

  /** @param serviceTokenParam token de servicio M2M estático, o vacío
   * @param tokenProviderParam emisor de tokens M2M si el estático está vacío */
  public CourseServiceBearerToken(
      @Value("${llm.courses.service-token:}") String serviceTokenParam,
      CourseServiceTokenProvider tokenProviderParam) {
    this.serviceToken = serviceTokenParam;
    this.tokenProvider = tokenProviderParam;
  }

  /** @return el token a enviar como Bearer
   * @throws RuntimeException si el emisor no logra obtener un token */
  public String value() {
    if ((serviceToken == null || serviceToken.isBlank()) && tokenProvider != null) {
      return tokenProvider.getAccessToken();
    }
    return serviceToken;
  }
}
