package ar.edu.utn.frc.tup.piv.llm.application.model;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import java.time.Duration;
import java.time.Instant;

/** Application request for a calibration model invocation.
 * @param modelId selected model identifier
 * @param prompt evaluator prompt
 * @param settings inference settings
 * @param timeout invocation timeout
 * @param deadline fin del tope de tiempo de la corrida; nulo si no hay
 */
public record CalibrationProviderInvocation(
    String modelId, String prompt, InferenceSettings settings, Duration timeout, Instant deadline) {

  /** Invocación sin tope de tiempo de corrida.
   * @param modelIdParam selected model identifier
   * @param promptParam evaluator prompt
   * @param settingsParam inference settings
   * @param timeoutParam invocation timeout */
  public CalibrationProviderInvocation(
      String modelIdParam, String promptParam, InferenceSettings settingsParam, Duration timeoutParam) {
    this(modelIdParam, promptParam, settingsParam, timeoutParam, null);
  }
}
