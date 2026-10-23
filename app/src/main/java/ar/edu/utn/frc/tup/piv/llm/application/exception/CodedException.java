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

  /** Identificador estable del error, un valor del catálogo. */
  private final String errorCode;
  /** Datos variables del mensaje (ids, plazos, scope faltante). */
  private final transient Map<String, Object> errorParams;
  /** Errores de validación por campo. */
  private final transient List<Map<String, Object>> fieldErrors;
  /** Estado HTTP explícito, o {@code null} para usar el del catálogo. */
  private Integer explicitStatus;

  /** Crea la excepción sin datos variables.
   * @param codeParam código del catálogo
   * @param detail texto para humanos */
  public CodedException(String codeParam, String detail) {
    this(codeParam, detail, Map.of(), List.of(), null);
  }

  /** Crea la excepción con datos variables.
   * @param codeParam código del catálogo
   * @param detail texto para humanos
   * @param paramsParam datos variables del mensaje */
  public CodedException(String codeParam, String detail, Map<String, Object> paramsParam) {
    this(codeParam, detail, paramsParam, List.of(), null);
  }

  /** Crea la excepción con causa.
   * @param codeParam código del catálogo
   * @param detail texto para humanos
   * @param cause causa original */
  public CodedException(String codeParam, String detail, Throwable cause) {
    this(codeParam, detail, Map.of(), List.of(), cause);
  }

  /** Crea la excepción con datos variables y errores por campo.
   * @param codeParam código del catálogo
   * @param detail texto para humanos
   * @param paramsParam datos variables del mensaje
   * @param errorsParam errores de validación por campo */
  public CodedException(
      String codeParam, String detail, Map<String, Object> paramsParam,
      List<Map<String, Object>> errorsParam) {
    this(codeParam, detail, paramsParam, errorsParam, null);
  }

  /** Crea la excepción completa.
   * @param codeParam código del catálogo
   * @param detail texto para humanos
   * @param paramsParam datos variables
   * @param errorsParam errores por campo
   * @param cause causa original, puede ser {@code null} */
  public CodedException(
      String codeParam, String detail, Map<String, Object> paramsParam,
      List<Map<String, Object>> errorsParam, Throwable cause) {
    super(detail, cause);
    this.errorCode = codeParam;
    this.errorParams = paramsParam == null ? Map.of() : Map.copyOf(paramsParam);
    this.fieldErrors = errorsParam == null ? List.of() : List.copyOf(errorsParam);
  }

  /** Fija el estado HTTP que se responde, en vez del del catálogo.
   * @param status estado HTTP a responder
   * @return esta misma excepción */
  public CodedException withHttpStatus(int status) {
    this.explicitStatus = status;
    return this;
  }

  /** Variante con estado HTTP explícito, para conservar el estado histórico.
   * @param status estado HTTP a responder
   * @param code código del catálogo
   * @param detail texto para humanos
   * @return la excepción con ese estado */
  public static CodedException withStatus(int status, String code, String detail) {
    return new CodedException(code, detail).withHttpStatus(status);
  }

  /** @return código del catálogo */
  public String code() {
    return errorCode;
  }

  /** @return datos variables del mensaje */
  public Map<String, Object> params() {
    return errorParams;
  }

  /** @return errores de validación por campo */
  public List<Map<String, Object>> errors() {
    return fieldErrors;
  }

  /** @return estado HTTP explícito, o {@code null} si manda el catálogo */
  public Integer httpStatus() {
    return explicitStatus;
  }
}
