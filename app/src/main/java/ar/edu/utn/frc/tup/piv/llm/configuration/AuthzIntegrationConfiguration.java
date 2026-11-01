package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.p4.authz.AuthzErrorResponder;
import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionSource;
import ar.edu.utn.frc.tup.p4.authz.ServiceTokenProvider;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.http.GatewayPermissionSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.client.RestClient;

/**
 * Wires the Users permission lookup. Service tokens come from the shared provider
 * of the authorization starter, configured under {@code authz.service-token.*}.
 */
@Configuration
public class AuthzIntegrationConfiguration {

  /**
   * Uses the Jackson 2 HTTP client from this service.
   * @param builder shared REST client builder
   * @param tokens shared service token provider of the starter
   * @param properties authorization header configuration
   * @param usersBaseUrl Users authorization endpoint base URL
   * @return permission source compatible with this service's Jackson version */
  @Bean
  public PermissionSource authzPermissionSource(
      RestClient.Builder builder,
      ServiceTokenProvider tokens,
      AuthzProperties properties,
      @Value("${authz.users-base-url:}") String usersBaseUrl) {
    if (usersBaseUrl == null || usersBaseUrl.isBlank()) {
      return userId -> {
        throw new ar.edu.utn.frc.tup.p4.authz.UsersUnavailableException();
      };
    }
    var client = builder.clone().baseUrl(usersBaseUrl).build();
    return new GatewayPermissionSource(client, tokens, properties.getHeaders());
  }

  /**
   * Preserves the LLM ProblemDetail contract for starter errors.
   * @return RFC 7807 responder for authorization failures
   */
  @Bean
  public AuthzErrorResponder authzErrorResponder() {
    return new AuthzErrorResponder() {
      @Override
      public ResponseEntity<?> notFound() {
        return response(HttpStatus.NOT_FOUND, "Recurso no disponible",
            "El recurso solicitado no está disponible", "not_found");
      }

      @Override
      public ResponseEntity<?> denied() {
        return response(HttpStatus.FORBIDDEN, "Acceso denegado",
            "No tenés permiso para esta acción", "forbidden");
      }

      private ResponseEntity<ProblemDetail> response(
          HttpStatus status, String title, String detail, String error) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        var attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servletAttributes) {
          var request = servletAttributes.getRequest();
          problem.setProperty("request_id", request.getHeader(IdentityHeaders.REQUEST_ID));
          String traceparent = request.getHeader(IdentityHeaders.TRACEPARENT);
          if (traceparent != null) {
            problem.setProperty(IdentityHeaders.TRACEPARENT, traceparent);
          }
        }
        problem.setProperty("error", error);
        return ResponseEntity.status(status)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(problem);
      }
    };
  }
}
