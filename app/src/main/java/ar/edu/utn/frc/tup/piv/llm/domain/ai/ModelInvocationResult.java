package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.UUID;


public record ModelInvocationResult(
    String text, String provider, String model, Integer inputTokens, Integer outputTokens,
    UUID deploymentId, String profileHash, UUID profileSnapshotId,
    String systemPrompt, String userPrompt, UUID invocationId) {

  /** Construye el resultado sin conteo de tokens, para cuando el proveedor no
   * los informó.
   * @param textParam texto generado por el modelo
   * @param providerParam proveedor que generó la respuesta
   * @param modelParam modelo usado */
  public ModelInvocationResult(String textParam, String providerParam, String modelParam) {
    this(textParam, providerParam, modelParam, null, null, null, null, null, null, null,
        UUID.randomUUID());
  }

  /** Construye un resultado con identidad de deployment y conteos de tokens. */
  public ModelInvocationResult(String textParam, String providerParam, String modelParam,
      Integer inputTokensParam, Integer outputTokensParam) {
    this(textParam, providerParam, modelParam, inputTokensParam, outputTokensParam, null, null,
        null, null, null, UUID.randomUUID());
  }

  /** Construction preserving resolved structured profile identity. */
  public ModelInvocationResult(String textParam, String providerParam, String modelParam,
      Integer inputTokensParam, Integer outputTokensParam, UUID deploymentIdParam) {
    this(textParam, providerParam, modelParam, inputTokensParam, outputTokensParam,
        deploymentIdParam, null, null, null, null, UUID.randomUUID());
  }

  /** Adds immutable EVALUATOR request context to a gateway response.
   * @param result provider response
   * @param context exact profile and prompt identity */
  public static ModelInvocationResult withEvaluatorContext(
      ModelInvocationResult result, EvaluatorContext context) {
    return new ModelInvocationResult(result.text(), result.provider(), result.model(),
        result.inputTokens(), result.outputTokens(), context.deploymentId(), context.profileHash(),
        context.profileSnapshotId(), context.systemPrompt(), context.userPrompt(), result.invocationId());
  }

  /** Immutable EVALUATOR profile and prompt identity.
   * @param deploymentId selected deployment
   * @param profileHash effective profile hash
   * @param profileSnapshotId persisted profile snapshot ID
   * @param systemPrompt effective system prompt
   * @param userPrompt effective user prompt */
  public record EvaluatorContext(UUID deploymentId, String profileHash, UUID profileSnapshotId,
      String systemPrompt, String userPrompt) { }

}
