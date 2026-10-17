package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.NonTransient;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Spec;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Timeout;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Transient;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Despacha un intento contextual con timeout efectivo y cancelación del task. */
final class TutorTimedCall {
  private TutorTimedCall() { }

  /** @param <T> tipo de respuesta
   * @param spec llamada concreta
   * @param timeout tiempo efectivo restante
   * @return respuesta del provider */
  static <T> T call(Spec<T> spec, Duration timeout) {
    var task = new FutureTask<>(AiCallScope.propagate(() -> spec.timedCall().apply(timeout))::get);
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
      if (GatewayCallFailure.isNonTransient(cause)) {
        throw new NonTransient((RuntimeException) cause, exception);
      }
      throw new Transient(exception);
    }
  }

}
