package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProblemDetailsFactory;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/** Stateless, sin CSRF/basic/form. Lo público sale de `${app.api.public-path}`
 * por @Value, NUNCA literal. 401/403 en application/problem+json con `code`.
 * DEC-08: NO hay `.oauth2ResourceServer(...)`. El JWT lo valida el gateway.
 * <p>Incluye el matcher exacto `publicPath` ADEMÁS de `publicPath + "/**"`. */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

  /** Tipo del problema de autenticación. */
  private static final URI UNAUTHENTICATED_TYPE =
      URI.create("https://tpi.utn.frc/errors/no-autenticado");
  /** Tipo del problema de autorización. */
  private static final URI ACCESS_DENIED_TYPE =
      URI.create("https://tpi.utn.frc/errors/access-denied");

  /** Gateway identity filter. */
  private final GatewayIdentityFilter identityFilter;
  /** Organization receiving rule. */
  private final OrganizationReceivingFilter receivingFilter;
  /** Course ownership filter. */
  private final CourseOrganizationGateFilter courseGate;
  /** Serializer used for security errors. */
  private final ObjectMapper objectMapper;
  /** Prefix for public routes. */
  private final String publicPath;

  /** @param identityFilterParam filtro que resuelve la identidad desde headers
   * @param receivingFilterParam regla de recepción de organización
   * @param courseGateParam filtro que ata cada curso a su organización
   * @param objectMapperParam serializador JSON para los problemas de error
   * @param publicPathParam prefijo de rutas públicas */
  public SecurityConfig(
      GatewayIdentityFilter identityFilterParam,
      OrganizationReceivingFilter receivingFilterParam,
      CourseOrganizationGateFilter courseGateParam,
      ObjectMapper objectMapperParam,
      @Value("${app.api.public-path}") String publicPathParam) {
    this.identityFilter = identityFilterParam;
    this.receivingFilter = receivingFilterParam;
    this.courseGate = courseGateParam;
    this.objectMapper = objectMapperParam;
    this.publicPath = publicPathParam;
  }

  /** @param http builder de seguridad HTTP de Spring Security
   * @return la cadena de filtros configurada */
  @Bean
  SecurityFilterChain chain(HttpSecurity http) {
    try {
      return http.csrf(csrf -> csrf.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .httpBasic(b -> b.disable())
        .formLogin(f -> f.disable())
        .addFilterBefore(identityFilter, UsernamePasswordAuthenticationFilter.class)
        .addFilterAfter(receivingFilter, GatewayIdentityFilter.class)
        .addFilterAfter(courseGate, OrganizationReceivingFilter.class)
        .authorizeHttpRequests(
            a ->
                // The ASYNC dispatch only completes a response (SSE, DeferredResult) whose
                // REQUEST dispatch was already authorized; the identity filters do not run
                // again on it, so authorizing it would deny a response being finished.
                a.dispatcherTypeMatchers(DispatcherType.ASYNC)
                    .permitAll()
                    .requestMatchers(publicPath, publicPath + "/**")
                    .permitAll()
                    .requestMatchers("/actuator/health/**", "/actuator/info/**")
                    .permitAll()
                    .requestMatchers("/actuator/prometheus")
                    .permitAll()
                    .requestMatchers("/error")
                    .permitAll()
                    .anyRequest()
                    .authenticated())
        .exceptionHandling(
            e ->
                e.authenticationEntryPoint(
                        (request, response, ex) ->
                            writeProblem(
                                response,
                                objectMapper,
                                request.getRequestURI(),
                                new SecurityProblem(
                                    HttpStatus.UNAUTHORIZED,
                                    UNAUTHENTICATED_TYPE,
                                    "No autenticado",
                                    "El request no trae headers de identidad validados.",
                                    LlmErrorCode.UNAUTHENTICATED)))
                    .accessDeniedHandler(
                        (request, response, ex) ->
                            writeProblem(
                                response,
                                objectMapper,
                                request.getRequestURI(),
                                new SecurityProblem(
                                    HttpStatus.FORBIDDEN,
                                    ACCESS_DENIED_TYPE,
                                    "Access denied",
                                    "You do not have permission for this operation.",
                                    LlmErrorCode.FORBIDDEN))))
          .build();
    } catch (Exception exception) {
      throw new IllegalStateException("No se pudo construir la cadena de seguridad", exception);
    }
  }

  /** Escribe un problema RFC 9457 con la forma común de error.
   * @param response respuesta HTTP a completar
   * @param objectMapper serializador JSON
   * @param requestUri URI pedida
   * @param spec datos del problema de seguridad
   * @throws IOException si falla la escritura */
  private static void writeProblem(
      HttpServletResponse response,
      ObjectMapper objectMapper,
      String requestUri,
      SecurityProblem spec) throws IOException {
    ProblemDetail problem =
        ProblemDetailsFactory.build(
            spec.status(), spec.detail(), spec.code().code(), null);
    problem.setType(spec.type());
    problem.setTitle(spec.title());
    problem.setInstance(URI.create(requestUri));
    response.setStatus(spec.status().value());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    objectMapper.writeValue(response.getWriter(), problem);
  }

  /** Problema de seguridad a escribir en la respuesta.
   * @param status estado HTTP
   * @param type tipo del problema
   * @param title título
   * @param detail detalle para humanos
   * @param code código del catálogo */
  private record SecurityProblem(
      HttpStatus status, URI type, String title, String detail, LlmErrorCode code) { }

}
