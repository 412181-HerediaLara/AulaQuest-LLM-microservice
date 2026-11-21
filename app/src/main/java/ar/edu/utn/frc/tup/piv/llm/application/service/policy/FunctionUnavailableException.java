package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Decision;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Reason;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** La política de la organización corta la función para esta llamada. El
 * código le dice al front qué mostrar; {@code retryAfter} (ISO-8601) llega en
 * los parámetros cuando se sabe desde cuándo reintentar. */
public final class FunctionUnavailableException extends CodedException {
  private static final long serialVersionUID = 1L;

  /** Motivo del resolver que cortó la función. */
  private final Reason cutReason;

  /** @param reasonParam motivo del resolver
   * @param code código del catálogo
   * @param detail texto para humanos
   * @param params datos variables: función, dependencia, desde cuándo reintentar */
  private FunctionUnavailableException(Reason reasonParam, String code, String detail, Map<String, Object> params) {
    super(code, detail, params);
    this.cutReason = reasonParam;
  }

  /** @return el motivo del resolver que cortó la función (distingue la key
   *     suspendida de la sin saldo, que comparten código) */
  public Reason reason() {
    return cutReason;
  }

  /** @param decision decisión UNAVAILABLE tomada por la política
   * @return la excepción con el código que corresponde al motivo */
  public static FunctionUnavailableException of(Decision decision) {
    Reason reason = decision.reason();
    var params = new LinkedHashMap<String, Object>();
    if (decision.dependency() != null) {
      params.put("dependency", decision.dependency().name());
    }
    retry(params, decision.retryAfter());
    return new FunctionUnavailableException(reason, codeOf(reason), detailOf(decision), params);
  }

  /** La key del docente falló en la llamada y no hay respaldo.
   * @return la excepción de key del docente no disponible */
  public static FunctionUnavailableException teacherKeyFailed() {
    return new FunctionUnavailableException(Reason.KEY_SUSPENDED, CatalogCodes.LLM_TEACHER_KEY_UNAVAILABLE,
        detailOf(Reason.KEY_SUSPENDED), Map.of());
  }

  /** El respaldo no entra en el tope del curso.
   * @param reopens cuándo se libera el tope, o {@code null}
   * @return la excepción de tope de respaldo agotado */
  public static FunctionUnavailableException fallbackCapReached(Instant reopens) {
    var params = new LinkedHashMap<String, Object>();
    retry(params, reopens);
    return new FunctionUnavailableException(Reason.FALLBACK_CAP, CatalogCodes.LLM_FALLBACK_CAP_REACHED,
        detailOf(Reason.FALLBACK_CAP), params);
  }

  private static void retry(Map<String, Object> params, Instant retryAfter) {
    if (retryAfter != null) {
      params.put("retryAfter", retryAfter.toString());
    }
  }

  private static String codeOf(Reason reason) {
    return switch (reason) {
      case FUNCTION_OFF -> CatalogCodes.LLM_FUNCTION_OFF;
      case REQUIRES_TEACHER_KEY -> CatalogCodes.LLM_FUNCTION_REQUIRES_TEACHER_KEY;
      case KEY_SUSPENDED, KEY_NO_BALANCE -> CatalogCodes.LLM_TEACHER_KEY_UNAVAILABLE;
      case STUDENT_CAP -> CatalogCodes.LLM_TEACHER_KEY_STUDENT_CAP_REACHED;
      case FALLBACK_CAP -> CatalogCodes.LLM_FALLBACK_CAP_REACHED;
      case DEPENDENCY -> CatalogCodes.LLM_FUNCTION_DEPENDENCY_UNAVAILABLE;
      case NOT_ASSIGNED -> throw new IllegalArgumentException("Sin modelo asignado no es un corte de política");
    };
  }

  private static String detailOf(Decision decision) {
    if (decision.reason() == Reason.FUNCTION_OFF && decision.outcome().detail().coursePolicy()) {
      return "La función está apagada para este curso";
    }
    return detailOf(decision.reason());
  }

  private static String detailOf(Reason reason) {
    return switch (reason) {
      case FUNCTION_OFF -> "La función está apagada en la organización";
      case REQUIRES_TEACHER_KEY -> "La función necesita la key de un docente del curso";
      case KEY_SUSPENDED, KEY_NO_BALANCE -> "La key del docente no está disponible";
      case STUDENT_CAP -> "El alumno llegó al tope de la key del docente";
      case FALLBACK_CAP -> "El curso agotó el tope de respaldo a la organización";
      case DEPENDENCY -> "Una función de la que depende esta no está disponible";
      case NOT_ASSIGNED -> "La función no tiene modelo asignado";
    };
  }
}
