package ar.edu.utn.frc.tup.piv.llm.adapter.out.inference;

import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceProviderRejectedException;
import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.WaitReason;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decide qué hace la inferencia con una llamada que no salió. Sin generar y
 * con chance de salir en otro momento (breaker propio, tope diario, 429 sin
 * cuota agotada, 408, 5xx, cortes de conexión y fallas sin código HTTP): la
 * operación espera. El resto, un 4xx del pedido o la cuota agotada, es un
 * rechazo terminal sin cobro. Cada caso deja un WARN sin prompts, contenido de
 * alumnos ni mensajes del proveedor.
 */
final class InferenceProviderFailures {
  /** Logger; nunca recibe pedidos, salidas ni mensajes del proveedor. */
  private static final Logger LOG = LoggerFactory.getLogger(InferenceProviderFailures.class);
  /** Primer status HTTP de servidor. */
  private static final int SERVER_ERROR = 500;

  private InferenceProviderFailures() {
  }

  /** @param key operación que falló
   * @param model proveedor y modelo de la llamada
   * @param failure falla de la llamada
   * @return la excepción que decide si la operación espera o falla */
  static RuntimeException classify(InferenceKey key, String model, RuntimeException failure) {
    var provider = providerFailure(failure);
    String summary = summary(provider, failure);
    boolean waits = waits(failure, provider);
    warn(key, model, summary, failure, waits);
    if (failure instanceof BudgetExceededException) {
      return new InferenceProviderUnavailableException(WaitReason.BUDGET_EXHAUSTED, summary, failure);
    }
    if (waits) {
      return new InferenceProviderUnavailableException(WaitReason.MODEL_UNAVAILABLE, summary, failure);
    }
    return new InferenceProviderRejectedException("provider call failed", summary, failure);
  }

  private static boolean waits(RuntimeException failure, ProviderFailure provider) {
    if (failure instanceof BudgetExceededException || failure instanceof ProviderUnavailableException
        || provider == null) {
      return true;
    }
    Integer status = provider.httpStatus();
    return switch (provider.category()) {
      case CAPACITY_LIMITED -> !provider.economicExhausted();
      case TIMEOUT, TRANSPORT_FAILURE, PROVIDER_FAILURE -> true;
      case UNKNOWN -> status == null || status >= SERVER_ERROR;
      case INVALID_REQUEST, INVALID_CONFIGURATION, ACCESS_DENIED, RESOURCE_NOT_FOUND -> false;
    };
  }

  private static void warn(InferenceKey key, String model, String summary, RuntimeException failure, boolean waits) {
    LOG.warn("Fallo del proveedor en la inferencia {} (curso-cohorte {}, modelo {}): {}, excepcion {}, {}",
        key.inferenceId(), key.courseCohortId(), model, summary, failure.getClass().getSimpleName(),
        waits ? "se reintenta" : "rechazo terminal");
  }

  // Solo el status y la categoría que el adapter comprobó: nunca el mensaje.
  private static String summary(ProviderFailure provider, RuntimeException failure) {
    if (provider == null) {
      return failure.getClass().getSimpleName();
    }
    return provider.httpStatus() == null ? provider.category().name()
        : "HTTP " + provider.httpStatus() + " (" + provider.category().name() + ")";
  }

  private static ProviderFailure providerFailure(Throwable failure) {
    Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
    for (Throwable cause = failure; cause != null && visited.add(cause); cause = cause.getCause()) {
      if (cause instanceof ProviderException provider && provider.metadata() != null) {
        return provider.metadata();
      }
    }
    return null;
  }
}
