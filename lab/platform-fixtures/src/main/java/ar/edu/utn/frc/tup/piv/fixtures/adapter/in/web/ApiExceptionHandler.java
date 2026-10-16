package ar.edu.utn.frc.tup.piv.fixtures.adapter.in.web;

import ar.edu.utn.frc.tup.piv.fixtures.application.exception.ForbiddenRequestException;
import ar.edu.utn.frc.tup.piv.fixtures.application.exception.InvalidClientException;
import ar.edu.utn.frc.tup.piv.fixtures.application.exception.InvalidRequestException;
import ar.edu.utn.frc.tup.piv.fixtures.application.exception.ResourceNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Traduce errores a RFC 7807 (ProblemDetail) sin filtrar detalles internos. */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

  /** Logger del manejador de errores. */
  private static final Logger LOGGER = LoggerFactory.getLogger(ApiExceptionHandler.class);

  /** Constructor por defecto gestionado por Spring. */
  protected ApiExceptionHandler() {
    super();
  }

  /**
   * @param ex recurso inexistente
   * @return 404 en formato ProblemDetail
   */
  @ExceptionHandler(ResourceNotFoundException.class)
  public ProblemDetail notFound(ResourceNotFoundException ex) {
    return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
  }

  /**
   * @param ex solicitud inválida
   * @return 400 en formato ProblemDetail
   */
  @ExceptionHandler(InvalidRequestException.class)
  public ProblemDetail badRequest(InvalidRequestException ex) {
    return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
  }

  /**
   * @param ex credenciales M2M inválidas
   * @return 401 en formato ProblemDetail
   */
  @ExceptionHandler(InvalidClientException.class)
  public ProblemDetail unauthorized(InvalidClientException ex) {
    return ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, ex.getMessage());
  }

  /**
   * @param ex cliente autenticado sin permiso para esa audiencia o scope
   * @return 403 en formato ProblemDetail
   */
  @ExceptionHandler(ForbiddenRequestException.class)
  public ProblemDetail forbidden(ForbiddenRequestException ex) {
    return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, ex.getMessage());
  }

  /**
   * @param ex fallo de la base propia del simulador
   * @return 503 controlado, sin detalles de la base
   */
  @ExceptionHandler(DataAccessException.class)
  public ProblemDetail databaseUnavailable(DataAccessException ex) {
    LOGGER.error("Fallo de acceso a la base del simulador", ex);
    return ProblemDetail.forStatusAndDetail(
        HttpStatus.SERVICE_UNAVAILABLE, "La base del simulador no está disponible");
  }

  /**
   * @param ex error no previsto
   * @return 500 genérico, sin stacktrace en la respuesta
   */
  @ExceptionHandler(Exception.class)
  public ProblemDetail unexpected(Exception ex) {
    LOGGER.error("Error no controlado en el simulador", ex);
    return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Error interno del simulador");
  }
}
