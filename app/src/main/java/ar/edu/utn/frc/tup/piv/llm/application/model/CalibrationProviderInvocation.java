package ar.edu.utn.frc.tup.piv.llm.application.model;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import java.time.Duration;

/** Application request for a calibration model invocation.
 * @param modelId selected model identifier
 * @param prompt evaluator prompt
 * @param settings inference settings
 * @param timeout invocation timeout
 */
public record CalibrationProviderInvocation(
    String modelId, String prompt, InferenceSettings settings, Duration timeout) { }
