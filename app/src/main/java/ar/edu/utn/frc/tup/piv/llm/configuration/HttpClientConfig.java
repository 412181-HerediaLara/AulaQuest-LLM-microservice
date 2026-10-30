package ar.edu.utn.frc.tup.piv.llm.configuration;

import jakarta.servlet.http.HttpServletRequest;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Cliente hacia el Gateway para llamadas micro-a-micro. Propaga la traza:
 * copia traceparent y X-Request-Id del request entrante al saliente. */
@Configuration
public class HttpClientConfig {

  /** Bounds the Boot-managed builders while preserving tracing customizers.
   * Clients with a stricter request factory keep their own limits.
   * @param connectTimeoutMs maximum connection duration in milliseconds
   * @param readTimeoutMs maximum response duration in milliseconds
   * @return default transport customization */
  @Bean
  RestClientCustomizer gatewayTimeouts(
      @Value("${app.http.connect-timeout-ms:1500}") long connectTimeoutMs,
      @Value("${app.http.read-timeout-ms:3000}") long readTimeoutMs) {
    if (connectTimeoutMs < 1 || readTimeoutMs < 1) {
      throw new IllegalArgumentException("HTTP timeouts must be positive");
    }
    var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(Duration.ofMillis(connectTimeoutMs)).build());
    factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
    return builder -> builder.requestFactory(factory);
  }

  /** Cliente HTTP hacia el API Gateway que propaga {@code traceparent} y {@code
   * X-Request-Id} del request entrante al saliente.
   * @param builder builder base a partir del cual se configura el cliente
   * @param gatewayUrl URL base del Gateway
   * @return cliente configurado con la URL base */
  @Bean
  RestClient gatewayRestClient(
      RestClient.Builder builder,
      @Value("${app.gateway-url:http://api-gateway:8080}") String gatewayUrl) {
    return builder.clone()
        .baseUrl(gatewayUrl)
        .requestInterceptor(
            (request, body, execution) -> {
              HttpServletRequest entrante = requestEntrante();
              if (entrante != null) {
                copiar(entrante, request, "traceparent");
                copiar(entrante, request, IdentityHeaders.REQUEST_ID);
              }
              return execution.execute(request, body);
            })
        .build();
  }

  private HttpServletRequest requestEntrante() {
    var attrs = RequestContextHolder.getRequestAttributes();
    return attrs instanceof ServletRequestAttributes sra ? sra.getRequest() : null;
  }

  private void copiar(
      HttpServletRequest entrante, org.springframework.http.HttpRequest saliente, String header) {
    String valor = entrante.getHeader(header);
    if (valor != null && !valor.isBlank()) {
      saliente.getHeaders().set(header, valor);
    }
  }
}
