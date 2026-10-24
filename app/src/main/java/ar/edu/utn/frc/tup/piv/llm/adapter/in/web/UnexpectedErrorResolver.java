package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

/**
 * Último recurso del pipeline MVC: excepción no manejada → 500 en problem+json.
 *
 * <p>Precedencia más baja: corre después de los {@code @ExceptionHandler} del
 * servicio, así el cause-walking de Spring sigue resolviendo las reglas de
 * negocio envueltas por JPA.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public final class UnexpectedErrorResolver implements HandlerExceptionResolver, Ordered {

  /** Logger de infraestructura. */
  private static final Logger LOG = LoggerFactory.getLogger(UnexpectedErrorResolver.class);

  /** Serializador JSON para escribir el problema. */
  private final ObjectMapper objectMapper;

  /** @param objectMapperParam serializador JSON de la aplicación */
  public UnexpectedErrorResolver(ObjectMapper objectMapperParam) {
    this.objectMapper = objectMapperParam;
  }

  @Override
  public ModelAndView resolveException(
      HttpServletRequest request, HttpServletResponse response, Object handler, Exception exception) {
    if (response.isCommitted()) {
      return null;
    }
    LOG.error("Error no previsto en {} [failureType={}]",
        request.getRequestURI(), exception.getClass().getSimpleName());
    ProblemDetail problem =
        ProblemDetailsFactory.build(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "Ocurrió un error inesperado.",
            LlmErrorCode.INTERNAL_ERROR.code(),
            request);
    response.setStatus(HttpStatus.INTERNAL_SERVER_ERROR.value());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    try {
      objectMapper.writeValue(response.getWriter(), problem);
    } catch (IOException ioException) {
      LOG.error("No se pudo escribir el problema de error [failureType={}]", ioException.getClass().getSimpleName());
    }
    return new ModelAndView();
  }

  @Override
  public int getOrder() {
    return LOWEST_PRECEDENCE;
  }
}
