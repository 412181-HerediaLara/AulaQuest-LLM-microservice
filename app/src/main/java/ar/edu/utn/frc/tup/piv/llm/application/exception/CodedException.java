package ar.edu.utn.frc.tup.piv.llm.application.exception;

import java.util.List;
import java.util.Map;

/**
 * Falla de negocio o de entrada identificada por un código del catálogo de
 * errores. No depende de Spring: el adaptador web resuelve el estado HTTP a
 * partir del código, salvo que se indique uno explícito para conservar el
 * estado que el endpoint ya devolvía.
 */
public class CodedException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  private final String code;
  private final transient Map<String, Object> params;
  private final transient List<Map<String, Object>> errors;
  private final Integer httpStatus;

  /** Crea la excepción sin datos variables.
   * @param code código del catálogo
   * @param detail texto para humanos */
  public CodedException(String code, String detail) {
    this(code, detail, Map.of(), List.of(), null, null);
  }

  /** Crea la excepción con datos variables.
   * @param code código del catálogo
   * @param detail texto para humanos
   * @param params datos variables del mensaje */
  public CodedException(String code, String detail, Map<String, Object> params) {
    this(code, detail, params, List.of(), null, null);
  }

  /** Crea la excepción con causa.
   * @param code código del catálogo
   * @param detail texto para humanos
   * @param cause causa original */
  public CodedException(String code, String detail, Throwable cause) {
    this(code, detail, Map.of(), List.of(), null, cause);
  }

  /** Crea la excepción con datos variables y errores por campo.
   * @param code código del catálogo
   * @param detail texto para humanos
   * @param params datos variables del mensaje
   * @param errors errores de validación por campo */
  public CodedException(
      String code, String detail, Map<String, Object> params,
      List<Map<String, Object>> errors) {
    this(code, detail, params, errors, null, null);
  }

  /** Crea la excepción completa.
   * @param code código del catálogo
   * @param detail texto para humanos
   * @param params datos variables del mensaje
   * @param errors errores de validación por campo
   * @param httpStatus estado HTTP explícito, {@code null} para usar el del catálogo
   * @param cause causa original, puede ser {@code null} */
  public CodedException(
      String code, String detail, Map<String, Object> params,
      List<Map<String, Object>> errors, Integer httpStatus, Throwable cause) {
    super(detail, cause);
    this.code = code;
    this.params = params == null ? Map.of() : Map.copyOf(params);
    this.errors = errors == null ? List.of() : List.copyOf(errors);
    this.httpStatus = httpStatus;
  }

  /** Variante con estado HTTP explícito, para conservar el estado histórico.
   * @param status estado HTTP a responder
   * @param code código del catálogo
   * @param detail texto para humanos
   * @return la excepción con ese estado */
  public static CodedException withStatus(int status, String code, String detail) {
    return new CodedException(code, detail, Map.of(), List.of(), status, null);
  }

  /** Variante con estado HTTP explícito, datos variables y causa.
   * @param status estado HTTP a responder
   * @param code código del catálogo
   * @param detail texto para humanos
   * @param params datos variables del mensaje
   * @param cause causa original, puede ser {@code null}
   * @return la excepción con ese estado */
  public static CodedException withStatus(
      int status, String code, String detail, Map<String, Object> params, Throwable cause) {
    return new CodedException(code, detail, params, List.of(), status, cause);
  }

  /** @return código del catálogo */
  public String code() {
    return code;
  }

  /** @return datos variables del mensaje */
  public Map<String, Object> params() {
    return params;
  }

  /** @return errores de validación por campo */
  public List<Map<String, Object>> errors() {
    return errors;
  }

  /** @return estado HTTP explícito, o {@code null} si manda el catálogo */
  public Integer httpStatus() {
    return httpStatus;
  }
}
