package ar.edu.utn.frc.tup.piv.llm.configuration;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

/**
 * 503 de la guarda de organización cuando Cursos no pudo confirmar la dueña de
 * una cohorte no registrada. Es pasajero: no usa el 404 uniforme, que se toma
 * como definitivo, y no dice nada de la cohorte.
 */
final class CourseOwnershipUnavailableResponse {

  /**
   * Segundos sugeridos antes de reintentar; el mismo valor que ya usa el
   * servicio para las demás dependencias caídas.
   */
  static final int RETRY_AFTER_SECONDS = 30;
  /** Código del catálogo de LLM para una dependencia no disponible. */
  static final String CODE = "SERVICE_UNAVAILABLE";
  /**
   * Dependencia que falló, con el mismo valor que los demás 503 por Cursos
   * ({@code params.dependency=courses}).
   */
  static final String DEPENDENCY = "courses";
  /** Código corto que ya usan los demás 503 de dependencias. */
  static final String ERROR = "dependency_unavailable";

  private CourseOwnershipUnavailableResponse() { }

  /**
   * Escribe el 503 con {@code Retry-After}.
   * @param request pedido en curso, para los encabezados de correlación
   * @param response respuesta a escribir
   * @param mapper serializador JSON
   * @throws IOException si no se puede escribir el cuerpo
   */
  static void write(
      HttpServletRequest request, HttpServletResponse response, ObjectMapper mapper)
      throws IOException {
    Map<String, Object> problem = new LinkedHashMap<>();
    problem.put("type", URI.create("about:blank"));
    problem.put("title", "Servicio no disponible");
    problem.put("status", HttpStatus.SERVICE_UNAVAILABLE.value());
    problem.put("detail",
        "No se pudo verificar la organización de la cohorte. Reintentá en unos segundos.");
    problem.put("code", CODE);
    problem.put("params", Map.of("dependency", DEPENDENCY));
    problem.put("error", ERROR);
    problem.put("retry_after", RETRY_AFTER_SECONDS);
    problem.put("request_id", request.getHeader(IdentityHeaders.REQUEST_ID));
    String traceparent = request.getHeader(IdentityHeaders.TRACEPARENT);
    if (traceparent != null) {
      problem.put(IdentityHeaders.TRACEPARENT, traceparent);
    }
    response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
    response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(RETRY_AFTER_SECONDS));
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    mapper.writeValue(response.getOutputStream(), problem);
  }
}
