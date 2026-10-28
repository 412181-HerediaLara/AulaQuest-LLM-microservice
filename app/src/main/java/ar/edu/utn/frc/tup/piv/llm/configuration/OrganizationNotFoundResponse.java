package ar.edu.utn.frc.tup.piv.llm.configuration;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

/**
 * Uniform 404 problem used when an organization context is missing or does not
 * own a resource.
 */
final class OrganizationNotFoundResponse {

  private OrganizationNotFoundResponse() { }

  /**
   * Writes the generic not-found problem without revealing why the resource is
   * unavailable.
   * @param request current request, used for correlation headers
   * @param response response to write
   * @param mapper JSON mapper
   * @throws IOException if the body cannot be written
   */
  static void write(
      HttpServletRequest request, HttpServletResponse response, ObjectMapper mapper)
      throws IOException {
    Map<String, Object> problem = new LinkedHashMap<>();
    problem.put("type", URI.create("about:blank"));
    problem.put("title", "Recurso no disponible");
    problem.put("status", HttpStatus.NOT_FOUND.value());
    problem.put("detail", "El recurso solicitado no está disponible");
    problem.put("error", "not_found");
    problem.put("request_id", request.getHeader(IdentityHeaders.REQUEST_ID));
    String traceparent = request.getHeader(IdentityHeaders.TRACEPARENT);
    if (traceparent != null) {
      problem.put(IdentityHeaders.TRACEPARENT, traceparent);
    }
    response.setStatus(HttpStatus.NOT_FOUND.value());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    mapper.writeValue(response.getOutputStream(), problem);
  }
}
