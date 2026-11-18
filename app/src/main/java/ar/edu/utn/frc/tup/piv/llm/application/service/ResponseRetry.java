package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.TruncatedModelResponseException;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.slf4j.Logger;

/** Runs a call and, when it fails in a way that is worth repeating, runs it
 * once more. The second failure is not caught. */
final class ResponseRetry {
  private ResponseRetry() { }

  /** @param <T> result type
   * @param call work to run, up to twice
   * @param retryable whether a failure of the first run deserves the second
   * @param beforeRetry notified with the first failure before the second run
   * @return the result of the first successful run */
  static <T> T once(
      Supplier<T> call, Predicate<RuntimeException> retryable, Consumer<RuntimeException> beforeRetry) {
    try {
      return call.get();
    } catch (RuntimeException first) {
      if (!retryable.test(first)) {
        throw first;
      }
      beforeRetry.accept(first);
      return call.get();
    }
  }

  /** @param failure failure of the first run
   * @return true for a schema failure that a new answer can fix; a truncated
   *     answer would be cut at the same place, so it is excluded */
  static boolean isSchemaFailure(RuntimeException failure) {
    return failure instanceof InvalidModelResponseException
        && !(failure instanceof TruncatedModelResponseException);
  }

  /** @param log where to write
   * @param attemptId attempt being evaluated
   * @param cause original failure, from which only a safe diagnostic is taken */
  static void logRetry(Logger log, UUID attemptId, Throwable cause) {
    log.warn("Intento {} con respuesta del evaluador inválida, se consulta una vez más{}",
        attemptId, EvaluatorOutputGuard.safeDiagnostic(cause));
  }
}
