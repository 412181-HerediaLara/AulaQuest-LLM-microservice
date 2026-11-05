package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.http.OrganizationServiceToken;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** Descarga un material legado desde Cursos por el API Gateway, con el
 * token M2M de servicio (HU 4477). Solo rutas relativas bajo
 * {@code /api/courses/}: el token nunca viaja a otro host. Las URLs
 * prefirmadas de Cursos van por {@link PresignedObjectDownloadAdapter}. */
@Component
public class GatewayCourseContentClient implements CourseContentPort {
  /** Status usado para señalar que el cuerpo superó el tope permitido. */
  private static final int PAYLOAD_TOO_LARGE = 413;

  /** Status de un destino rechazado antes de emitir la petición. */
  private static final int HTTP_BAD_REQUEST = 400;

  /** Único prefijo del Gateway al que se envía el token de servicio M2M. */
  private static final String COURSES_PREFIX = "/api/courses/";

  /** Cliente HTTP hacia Cursos, vía el API Gateway. */
  private final RestClient client;

  /** Token de servicio M2M usado para autenticarse ante el Gateway. */
  private final OrganizationServiceToken serviceToken;

  /** Tope de bytes aceptado para el binario descargado. */
  private final long maxBytes;

  /** @param builder builder de {@link RestClient}
   * @param gatewayBaseUrl URL base del Gateway para llamadas a Cursos
   * @param serviceTokenParam token de servicio M2M
   * @param maxBytesParam tope de bytes del binario, en bytes */
  public GatewayCourseContentClient(
      RestClient.Builder builder,
      @Value("${llm.courses.base-url}") String gatewayBaseUrl,
      OrganizationServiceToken serviceTokenParam,
      @Value("${llm.rag.max-upload-bytes:26214400}") long maxBytesParam) {
    this.client = builder.baseUrl(gatewayBaseUrl).requestFactory(withoutRedirects()).build();
    this.serviceToken = serviceTokenParam;
    this.maxBytes = maxBytesParam;
  }

  /** @param organizationId organización dueña
   * @param path ruta de descarga del binario
   * @param traceparent contexto de traza a propagar, o {@code null}
   * @param requestId identificador de correlación a propagar
   * @return los bytes del documento
   * @throws CourseContentException si la descarga falla o supera el tope */
  @Override
  public byte[] downloadDocument(UUID organizationId, String path, String traceparent, String requestId) {
    requireInternalPath(path);
    String token = serviceToken.forCourses(organizationId);
    byte[] body;
    try {
      // ponytail: bufferiza antes de medir; pasar a lectura acotada por stream
      // si Cursos
      // llegara a responder cuerpos de tamaño no confiable.
      body =
          client
              .get()
              .uri(path)
              .headers(headers -> propagate(headers, token, traceparent, requestId))
              .accept(MediaType.APPLICATION_OCTET_STREAM, MediaType.ALL)
              .retrieve()
              .body(byte[].class);
    } catch (RestClientResponseException responseFailure) {
      throw new CourseContentException(path, responseFailure.getStatusCode().value(), responseFailure);
    } catch (RuntimeException networkFailure) {
      throw new CourseContentException(path, 0, networkFailure);
    }
    if (body == null || body.length == 0) {
      throw new CourseContentException(path, 0, "El documento descargado está vacío");
    }
    if (body.length > maxBytes) {
      throw new CourseContentException(
          path, PAYLOAD_TOO_LARGE, "El documento supera el tamaño máximo permitido");
    }
    return body;
  }

  /** @param organizationId organización dueña
   * @param path ruta de transcripción del video
   * @param traceparent contexto de traza a propagar, o {@code null}
   * @param requestId identificador de correlación a propagar
   * @return el texto de la transcripción
   * @throws CourseContentException si la descarga falla o supera el tope */
  @Override
  public String downloadTranscript(UUID organizationId, String path, String traceparent, String requestId) {
    requireInternalPath(path);
    String token = serviceToken.forCourses(organizationId);
    byte[] body;
    try {
      body =
          client
              .get()
              .uri(path)
              .headers(headers -> propagate(headers, token, traceparent, requestId))
              .accept(MediaType.TEXT_PLAIN, MediaType.APPLICATION_JSON, MediaType.ALL)
              .retrieve()
              .body(byte[].class);
    } catch (RestClientResponseException responseFailure) {
      throw new CourseContentException(path, responseFailure.getStatusCode().value(), responseFailure);
    } catch (RuntimeException networkFailure) {
      throw new CourseContentException(path, 0, networkFailure);
    }
    if (body == null || body.length == 0) {
      throw new CourseContentException(path, 0, "La transcripción descargada está vacía");
    }
    if (body.length > maxBytes) {
      throw new CourseContentException(
          path, PAYLOAD_TOO_LARGE, "La transcripción supera el tamaño máximo permitido");
    }
    return new String(body, StandardCharsets.UTF_8);
  }

  /** La ruta debe ser relativa y caer bajo {@code /api/courses/}: este cliente
   * adjunta el token M2M, que no debe usarse contra otros servicios.
   * @param path ruta recibida en el evento de Kafka
   * @throws CourseContentException con status 400 (permanente) si no cumple */
  private void requireInternalPath(String path) {
    try {
      OutboundUrlGuard.requireGatewayRelativePath(path);
    } catch (IllegalArgumentException rejectedPath) {
      throw new CourseContentException(path, HTTP_BAD_REQUEST, rejectedPath);
    }
    if (!path.startsWith(COURSES_PREFIX)) {
      throw new CourseContentException(
          path,
          HTTP_BAD_REQUEST,
          "La ruta debe pertenecer a " + COURSES_PREFIX + " para no exponer el token M2M");
    }
  }

  /** @return request factory que no sigue redirects: una ruta interna del
   *     Gateway no redirige legitimamente, y seguirlo mandaría el Bearer de
   *     este cliente a otro host */
  private static ClientHttpRequestFactory withoutRedirects() {
    HttpClient noRedirects =
        HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    return new JdkClientHttpRequestFactory(noRedirects);
  }

  private void propagate(MultiValueMap<String, String> headers, String token, String traceparent, String requestId) {
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    if (requestId != null && !requestId.isBlank()) {
      headers.set("X-Request-Id", requestId);
    }
    if (traceparent != null && !traceparent.isBlank()) {
      headers.set("traceparent", traceparent);
    }
  }
}
