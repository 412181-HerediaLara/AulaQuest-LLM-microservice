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

  /** Destinatario que no es alumno activo del curso. */
  public static final String LLM_STUDENT_NOT_ACTIVE = "LLM_STUDENT_NOT_ACTIVE";
  /** El actor no es docente ni administra el curso. */
  public static final String LLM_COURSE_NOT_TEACHER = "LLM_COURSE_NOT_TEACHER";
  /** Identidad delegada ausente o inconsistente. */
  public static final String LLM_DELEGATED_IDENTITY_INVALID = "LLM_DELEGATED_IDENTITY_INVALID";
  /** Vista de consumo por usuario deshabilitada. */
  public static final String LLM_CONSUMPTION_VIEW_DISABLED = "LLM_CONSUMPTION_VIEW_DISABLED";
  /** La conversación no pertenece al curso. */
  public static final String LLM_CONVERSATION_COURSE_MISMATCH = "LLM_CONVERSATION_COURSE_MISMATCH";
  /** Archivo de fuente inválido. */
  public static final String LLM_RAG_INVALID_SOURCE_FILE = "LLM_RAG_INVALID_SOURCE_FILE";
  /** El golden set pide versiones que no están publicadas. */
  public static final String LLM_GOLDEN_SET_VERSIONS_NOT_PUBLISHED =
      "LLM_GOLDEN_SET_VERSIONS_NOT_PUBLISHED";
  /** Mención idempotente todavía en curso. */
  public static final String LLM_AGENT_MENTION_IN_PROGRESS = "LLM_AGENT_MENTION_IN_PROGRESS";
  /** Intento de manipulación bloqueado por el guardarraíl. */
  public static final String LLM_AGENT_GUARDRAIL_BLOCKED = "LLM_AGENT_GUARDRAIL_BLOCKED";
  /** Cuota diaria o tope por desafío agotado. */
  public static final String LLM_QUOTA_EXCEEDED = "LLM_QUOTA_EXCEEDED";
  /** Presupuesto de calibración excedido. */
  public static final String CALIBRATION_BUDGET_EXCEEDED = "CALIBRATION_BUDGET_EXCEEDED";
  /** Una dependencia de calibración no responde. */
  public static final String CALIBRATION_DEPENDENCY_FAILURE = "CALIBRATION_DEPENDENCY_FAILURE";
  /** Recurso de calibración no disponible (oculta existencia). */
  public static final String CALIBRATION_RESOURCE_NOT_FOUND = "CALIBRATION_RESOURCE_NOT_FOUND";
  /** Parámetro que nombra la dependencia que falló. */
  private static final String DEPENDENCY = "dependency";

  private CatalogCodes() {
  }

  /** Dependencia caída, sin respuesta a tiempo o con error de servidor.
   * @param detail texto para humanos
   * @param dependency nombre de la dependencia ({@code courses}, {@code identity}, ...)
   * @param cause causa original, puede ser {@code null}
   * @return falla {@code SERVICE_UNAVAILABLE} */
  public static CodedException unavailable(String detail, String dependency, Throwable cause) {
    return new CodedException(
        SERVICE_UNAVAILABLE, detail, Map.of(DEPENDENCY, dependency), List.of(), cause);
  }

  /** Dependencia con una respuesta ilegible o que no autoriza al servicio.
   * @param detail texto para humanos
   * @param dependency nombre de la dependencia
   * @param cause causa original, puede ser {@code null}
   * @return falla {@code BAD_GATEWAY} */
  public static CodedException badGateway(String detail, String dependency, Throwable cause) {
    return new CodedException(
        BAD_GATEWAY, detail, Map.of(DEPENDENCY, dependency), List.of(), cause);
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
