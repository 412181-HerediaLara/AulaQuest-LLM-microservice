package ar.edu.utn.frc.tup.piv.llm.application.exception;

import java.util.List;
import java.util.Map;

/**
 * Códigos del catálogo que la capa de aplicación puede lanzar. Replican los
 * nombres de {@code LlmErrorCode}, que vive en el adaptador web y por eso no
 * es accesible desde acá; un test mantiene ambas listas alineadas.
 */
public final class CatalogCodes {

  /** Cuerpo o parámetros inválidos. */
  public static final String VALIDATION_ERROR = "VALIDATION_ERROR";
  /** Campo obligatorio ausente. */
  public static final String VALIDATION_REQUIRED = "VALIDATION_REQUIRED";
  /** Valor fuera de rango. */
  public static final String VALIDATION_OUT_OF_RANGE = "VALIDATION_OUT_OF_RANGE";
  /** Valor no permitido. */
  public static final String VALIDATION_INVALID_VALUE = "VALIDATION_INVALID_VALUE";
  /** Valor más largo que el máximo. */
  public static final String VALIDATION_TOO_LONG = "VALIDATION_TOO_LONG";
  /** Permiso insuficiente. */
  public static final String FORBIDDEN = "FORBIDDEN";
  /** Dependencia caída. */
  public static final String SERVICE_UNAVAILABLE = "SERVICE_UNAVAILABLE";
  /** Dependencia con respuesta ilegible o inesperada. */
  public static final String BAD_GATEWAY = "BAD_GATEWAY";
  /** La nota ya fue apelada. */
  public static final String LLM_APPEAL_ALREADY_EXISTS = "LLM_APPEAL_ALREADY_EXISTS";
  /** Venció el plazo para apelar. */
  public static final String LLM_APPEAL_WINDOW_EXPIRED = "LLM_APPEAL_WINDOW_EXPIRED";
  /** La apelación ya fue resuelta. */
  public static final String LLM_APPEAL_ALREADY_RESOLVED = "LLM_APPEAL_ALREADY_RESOLVED";
  /** La nota no tiene apelación para resolver. */
  public static final String LLM_APPEAL_NOT_FOUND_FOR_GRADE = "LLM_APPEAL_NOT_FOUND_FOR_GRADE";
  /** Evaluación inexistente. */
  public static final String LLM_EVALUATION_NOT_FOUND = "LLM_EVALUATION_NOT_FOUND";

  private CatalogCodes() {
  }

  /** Falla de validación sin detalle por campo.
   * @param detail texto para humanos
   * @return falla {@code VALIDATION_ERROR} */
  public static CodedException invalid(String detail) {
    return new CodedException(VALIDATION_ERROR, detail);
  }

  /** Falla de validación que señala un campo y la regla que incumple.
   * @param detail texto para humanos
   * @param field nombre del campo inválido
   * @param fieldCode código de validación del campo
   * @param params datos variables de la regla (límites, valores permitidos)
   * @return falla {@code VALIDATION_ERROR} con un error por campo */
  public static CodedException invalid(
      String detail, String field, String fieldCode, Map<String, Object> params) {
    return new CodedException(
        VALIDATION_ERROR,
        detail,
        Map.of(),
        List.of(Map.of("field", field, "code", fieldCode, "params", params)));
  }
}
