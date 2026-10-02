package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.NonTransient;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Spec;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Timeout;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Transient;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Despacha un intento TUTOR con timeout y cancelación propios. */
final class TutorTimedCall {
  private TutorTimedCall() { }

  /** @param <T> tipo de respuesta
   * @param spec llamada concreta
   * @param timeout tiempo efectivo restante
   * @return respuesta del provider */
  static <T> T call(Spec<T> spec, Duration timeout) {
    var task = new FutureTask<>(() -> spec.timedCall().apply(timeout));
    Thread.startVirtualThread(task);
    try {
      return task.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
    } catch (java.util.concurrent.TimeoutException exception) {
      task.cancel(true);
      throw new Timeout(exception);
    } catch (InterruptedException exception) {
      task.cancel(true);
      Thread.currentThread().interrupt();
      throw new IllegalStateException(spec.failureMessage() + " (interrumpida)", exception);
    } catch (ExecutionException exception) {
      Throwable cause = exception.getCause();
      if (isNonTransient(cause)) {
        throw new NonTransient((RuntimeException) cause, exception);
      }
      throw new Transient(exception);
    }
  }

  /** @param cause causa recibida del provider
   * @return si el fallo impide reintentar el mismo provider */
  static boolean isNonTransient(Throwable cause) {
    if (cause instanceof ProviderException providerException) {
      String code = providerException.code();
      if (code == null) {
        return false;
      }
      if (code.startsWith("PROVIDER_HTTP_4")) {
        return true;
      }
      return switch (code) {
        case "INVALID_CREDENTIAL",
            "INVALID_CONFIGURATION",
            "INVALID_PROVIDER",
            "PROVIDER_NOT_INSTALLED",
            "PROVIDER_AUTHENTICATION_FAILED",
            "PROVIDER_INVALID_REQUEST",
            "PROVIDER_MODEL_NOT_FOUND" -> true;
        default -> false;
      };
    }
    return false;
  }
}
