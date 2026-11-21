package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import java.util.function.Supplier;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostScope;
import org.slf4j.MDC;

/** Alcance en el que las llamadas de IA se atribuyen a un dominio, curso y
 * usuario. Quien invoca abre el alcance alrededor de su llamada y el servicio
 * de modelos lo lee al armar la llamada al Gateway; sin alcance la llamada
 * queda sin atribuir. Solo vale en el hilo que lo abre. */
public final class AiCallScope {
  /** Atribucion vigente en este hilo. */
  private static final ThreadLocal<AiCallAttribution> ACTIVE_SCOPE =
      new ThreadLocal<>();

  /** Marca de autoría de calibración vigente en este hilo. */
  private static final ThreadLocal<Boolean> CALIBRATION_AUTHORING =
      new ThreadLocal<>();

  /** Marca de solo key del sistema vigente en este hilo. */
  private static final ThreadLocal<Boolean> SYSTEM_KEY_ONLY = new ThreadLocal<>();

  /** Credential scope selected for the current invocation. */
  private static final ThreadLocal<String> CREDENTIAL_SCOPE = new ThreadLocal<>();

  /**
   * Captures the selected credential scope for the duration of an invocation.
   *
   * @param <T> type returned by the body
   * @param scope credential scope to expose, or {@code null} to clear it
   * @param body work to run while the scope is bound
   * @return the value returned by the body
   */
  public static <T> T withCredentialScope(String scope, Supplier<T> body) {
    String previous = CREDENTIAL_SCOPE.get();
    if (scope == null) {
      CREDENTIAL_SCOPE.remove();
    } else {
      CREDENTIAL_SCOPE.set(scope);
    }
    try {
      return body.get();
    } finally {
      if (previous == null) {
        CREDENTIAL_SCOPE.remove();
      } else {
        CREDENTIAL_SCOPE.set(previous);
      }
    }
  }

  /** @return credential scope captured before dispatch, if known */
  public static String credentialScope() {
    return CREDENTIAL_SCOPE.get();
  }

  /** Las llamadas del cuerpo que no fijan su key no usan la del docente: así
   * un turno con la key del alumno nunca le cobra al docente sus controles.
   * @param <T> tipo del resultado
   * @param body trabajo que invoca al modelo
   * @return lo que devuelve el cuerpo */
  public static <T> T withSystemKeyOnly(Supplier<T> body) {
    Boolean previous = SYSTEM_KEY_ONLY.get();
    SYSTEM_KEY_ONLY.set(Boolean.TRUE);
    try {
      return body.get();
    } finally {
      if (previous == null) {
        SYSTEM_KEY_ONLY.remove();
      } else {
        SYSTEM_KEY_ONLY.set(previous);
      }
    }
  }

  /** @return si las llamadas de este hilo deben salir con la key del sistema */
  public static boolean systemKeyOnly() {
    return Boolean.TRUE.equals(SYSTEM_KEY_ONLY.get());
  }

  private AiCallScope() {
    // Clase utilitaria.
  }

  /** @param <T> tipo del resultado
   * @param attribution dominio, curso y usuario de las llamadas del cuerpo
   * @param body trabajo que invoca al modelo
   * @return lo que devuelve el cuerpo */
  public static <T> T with(AiCallAttribution attribution, Supplier<T> body) {
    AiCallAttribution previous = ACTIVE_SCOPE.get();
    ACTIVE_SCOPE.set(attribution);
    try {
      return institutional(attribution) ? ProviderCostScope.with(null, body) : body.get();
    } finally {
      if (previous == null) {
        ACTIVE_SCOPE.remove();
      } else {
        ACTIVE_SCOPE.set(previous);
      }
    }
  }

  /** Abre un alcance de autoría de calibración: las llamadas del cuerpo se
   * autorizan con el permiso de calibración de Cursos y no con la IA habilitada
   * del curso. Lo usa solo el worker del asistente del evaluador.
   * @param <T> tipo del resultado
   * @param body trabajo que invoca al modelo
   * @return lo que devuelve el cuerpo */
  public static <T> T withCalibrationAuthoring(Supplier<T> body) {
    Boolean previous = CALIBRATION_AUTHORING.get();
    CALIBRATION_AUTHORING.set(Boolean.TRUE);
    try {
      return body.get();
    } finally {
      if (previous == null) {
        CALIBRATION_AUTHORING.remove();
      } else {
        CALIBRATION_AUTHORING.set(previous);
      }
    }
  }

  /** @return si el hilo corre dentro de {@link #withCalibrationAuthoring} */
  public static boolean isCalibrationAuthoring() {
    return Boolean.TRUE.equals(CALIBRATION_AUTHORING.get());
  }

  private static boolean institutional(AiCallAttribution attribution) {
    if (attribution == null || attribution.domain() == null) {
      return false;
    }
    return switch (attribution.domain()) {
      case PLATFORM, MODERATION, EVALUATOR, GENERATOR, AUTHORING, OPEN_ANSWER_GRADER,
          PRACTICAL_GRADER, CALIBRATION_COPILOT -> true;
      default -> false;
    };
  }

  /** Captura atribución, correlación física y trazas para un worker explícito.
   * @param <T> resultado
   * @param body trabajo del worker
   * @return trabajo con restauración de todos los contextos */
  public static <T> Supplier<T> propagate(Supplier<T> body) {
    AiCallAttribution attribution = current();
    boolean calibrationAuthoring = isCalibrationAuthoring();
    var trace = MDC.getCopyOfContextMap();
    Supplier<T> physical = OrganizationScopeContext.propagateCurrent(
        ProviderCostScope.propagate(ProviderDispatchScope.propagate(
            ProviderSessionScope.propagate(GatewayPhysicalScope.propagate(body)))));
    return () -> {
      var previous = MDC.getCopyOfContextMap();
      Boolean previousCalibration = CALIBRATION_AUTHORING.get();
      CALIBRATION_AUTHORING.set(calibrationAuthoring);
      if (trace == null) {
        MDC.clear();
      } else {
        MDC.setContextMap(trace);
      }
      try {
        return with(attribution, physical);
      } finally {
        if (previousCalibration == null) {
          CALIBRATION_AUTHORING.remove();
        } else {
          CALIBRATION_AUTHORING.set(previousCalibration);
        }
        if (previous == null) {
          MDC.clear();
        } else {
          MDC.setContextMap(previous);
        }
      }
    };
  }

  /** @return la atribucion vigente, o {@link AiCallAttribution#NONE} */
  public static AiCallAttribution current() {
    AiCallAttribution attribution = ACTIVE_SCOPE.get();
    return attribution == null ? AiCallAttribution.NONE : attribution;
  }
}
