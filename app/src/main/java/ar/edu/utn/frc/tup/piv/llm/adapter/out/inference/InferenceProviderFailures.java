package ar.edu.utn.frc.tup.piv.llm.adapter.out.inference;

import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceOutcomeUnknownException;
import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceProviderRejectedException;
import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceRequestTooLargeException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyNotAllowedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.WaitReason;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Clasifica rechazos, fallas transitorias HTTP y resultados inciertos.
 * Un corte o una falla sin evidencia HTTP conserva la reserva y no se reenvía.
 * Los rechazos del pedido o de cuota son terminales; el resto seguro espera.
 * Los WARN no incluyen prompts, contenido de alumnos ni mensajes del proveedor.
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
    if (failure instanceof PersonalKeyNotAllowedException || failure instanceof InferenceRequestTooLargeException) {
      return failure;
    }
    var provider = providerFailure(failure);
    String summary = summary(provider, failure);
    if (provider != null && provider.category() == ProviderFailureCategory.REQUEST_TOO_LARGE) {
      return tooLarge(key, model, summary, failure);
    }
    if (uncertain(failure, provider)) {
      LOG.warn("Inferencia {} (curso-cohorte {}, modelo {}): {}; resultado incierto, no se reenvía",
          key.inferenceId(), key.courseCohortId(), model, summary);
      return new InferenceOutcomeUnknownException(summary, failure);
    }
    boolean waits = waits(failure, provider);
    warn(key, model, summary, failure, waits);
    if (failure instanceof BudgetExceededException) {
      return new InferenceProviderUnavailableException(WaitReason.BUDGET_EXHAUSTED, summary, failure);
    }
    if (waits) {
      return new InferenceProviderUnavailableException(WaitReason.MODEL_UNAVAILABLE, summary, failure,
          provider != null && provider.category() == ProviderFailureCategory.CAPACITY_LIMITED);
    }
    return new InferenceProviderRejectedException("provider call failed", summary, failure);
  }

  // La metadata de transporte no distingue una conexión rechazada de un corte
  // después de generar. Sin esa evidencia no es seguro liberar y reenviar.
  private static boolean uncertain(RuntimeException failure, ProviderFailure provider) {
    if (failure instanceof BudgetExceededException || failure instanceof ProviderUnavailableException) {
      return false;
    }
    return provider == null || provider.httpStatus() == null
        && switch (provider.category()) {
          case TRANSPORT_FAILURE, TIMEOUT, UNKNOWN, PROVIDER_FAILURE -> true;
          default -> false;
        };
  }

  private static boolean waits(RuntimeException failure, ProviderFailure provider) {
    if (failure instanceof BudgetExceededException || failure instanceof ProviderUnavailableException
        || provider == null) {
      return true;
    }
    Integer status = provider.httpStatus();
    return switch (provider.category()) {
      case CAPACITY_LIMITED -> !provider.economicExhausted();
      case TIMEOUT, PROVIDER_FAILURE -> true;
      case TRANSPORT_FAILURE -> false;
      case UNKNOWN -> status == null || status >= SERVER_ERROR;
      case INVALID_REQUEST, INVALID_CONFIGURATION, ACCESS_DENIED, RESOURCE_NOT_FOUND, REQUEST_TOO_LARGE -> false;
    };
  }

  // The provider's sanitized excerpt (type, code and its size message) is the
  // only provider text kept: without it the 2026-11-05 incident was
  // undiagnosable.
  private static RuntimeException tooLarge(InferenceKey key, String model, String summary, RuntimeException failure) {
    String diagnostic = ProviderException.diagnosticOf(failure);
    String detail = diagnostic == null ? summary : summary + "; proveedor: " + diagnostic;
    LOG.warn("Provider rejected inference {} (course-cohort {}, model {}) as too large: {}; terminal, not retried",
        key.inferenceId(), key.courseCohortId(), model, detail);
    return new InferenceRequestTooLargeException(detail, failure);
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
