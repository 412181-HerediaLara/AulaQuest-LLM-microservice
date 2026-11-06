package ar.edu.utn.frc.tup.piv.llm.application.inference;

/** The request does not fit the assigned deployment: the provider answered
 * HTTP 413 or a context-length code, or the pre-call guard found the estimate
 * above the deployment's configured {@code max_request_tokens}. Nothing was
 * generated or charged. Terminal for the same bytes on the same deployment:
 * the caller must trim the input or an operator must route the function to a
 * deployment with a larger limit. */
public class InferenceRequestTooLargeException extends InferenceProviderRejectedException {
  private static final long serialVersionUID = 1L;

  /** @param summaryParam what was rejected and the numbers, without prompts or
   * secrets
   * @param cause original failure, or {@code null} for the pre-call guard */
  public InferenceRequestTooLargeException(String summaryParam, Throwable cause) {
    super("request too large", summaryParam, cause);
  }
}
