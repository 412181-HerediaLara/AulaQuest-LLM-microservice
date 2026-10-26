package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Spec;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Timeout;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Transient;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.NonTransient;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Aísla el worker legacy.
 * Conserva timeout, interrupción y clasificación originales. */
final class LegacyTimedCall {
  private LegacyTimedCall() { }

  /** @param <T> resultado del adapter
   * @param spec llamada existente
   * @return resultado del worker contextualizado */
  static <T> T call(Spec<T> spec) {
    ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    try {
      return CompletableFuture.supplyAsync(AiCallScope.propagate(spec.call()), executor)
          .get(spec.timeout().toMillis(), TimeUnit.MILLISECONDS);
    } catch (java.util.concurrent.TimeoutException exception) {
      throw new Timeout(exception);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new NonTransient(new IllegalStateException(spec.failureMessage() + " (interrumpida)", exception));
    } catch (ExecutionException exception) {
      Throwable cause = exception.getCause();
      if (GatewayCallFailure.isNonTransient(cause)) {
        throw new NonTransient((RuntimeException) cause, exception);
      }
      throw new Transient(exception);
    } finally {
      executor.shutdownNow();
    }
  }
}
