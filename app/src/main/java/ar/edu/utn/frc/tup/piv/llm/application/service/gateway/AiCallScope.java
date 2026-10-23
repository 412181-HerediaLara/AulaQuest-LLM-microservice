package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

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

  private static boolean institutional(AiCallAttribution attribution) {
    if (attribution == null || attribution.domain() == null) {
      return false;
    }
    return switch (attribution.domain()) {
      case PLATFORM, MODERATION, EVALUATOR, GENERATOR, AUTHORING, OPEN_ANSWER_GRADER,
          PRACTICAL_GRADER -> true;
      default -> false;
    };
  }

  /** Captura atribución, correlación física y trazas para un worker explícito.
   * @param <T> resultado
   * @param body trabajo del worker
   * @return trabajo con restauración de todos los contextos */
  public static <T> Supplier<T> propagate(Supplier<T> body) {
    AiCallAttribution attribution = current();
    var trace = MDC.getCopyOfContextMap();
    Supplier<T> physical = ProviderCostScope.propagate(ProviderDispatchScope.propagate(GatewayPhysicalScope.propagate(body)));
    return () -> {
      var previous = MDC.getCopyOfContextMap();
      if (trace == null) {
        MDC.clear();
      } else {
        MDC.setContextMap(trace);
      }
      try {
        return with(attribution, physical);
      } finally {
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
