package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import java.util.Locale;

/** @param request pedido neutral de la invocación ya resuelta
 * @param deployment despliegue seleccionado
 * @param operation contexto TUTOR, si corresponde
 * @param maxOutputTokens tope pedido, o {@code null}
 * @param outputCapOverride tope explícito, o {@code null}
 * @param responseSchema esquema JSON que debe respetar la salida, o {@code null}
 * @param credentialId credencial con la que se llama en vez de la del despliegue (la key del
 *     alumno), o {@code null} */
public record ResolvedModelInvocation(
    ModelInvocationRequest request,
    ModelDeploymentSummary deployment,
    OperationDeadline operation,
    Integer maxOutputTokens,
    Integer outputCapOverride,
    String responseSchema,
    java.util.UUID credentialId) {

  /** Construye una invocación con la credencial del despliegue. */
  public ResolvedModelInvocation(ModelInvocationRequest requestParam, ModelDeploymentSummary deploymentParam,
      OperationDeadline operationParam, Integer maxOutputTokensParam, Integer outputCapOverrideParam,
      String responseSchemaParam) {
    this(requestParam, deploymentParam, operationParam, maxOutputTokensParam, outputCapOverrideParam,
        responseSchemaParam, null);
  }

  /** Construye una invocación legacy sin plazo global ni tope explícito. */
  public ResolvedModelInvocation(ModelInvocationRequest requestParam, ModelDeploymentSummary deploymentParam) {
    this(requestParam, deploymentParam, null, null, null, null, null);
  }

  /** Construye una invocación con plazo global y sin tope explícito. */
  public ResolvedModelInvocation(ModelInvocationRequest requestParam, ModelDeploymentSummary deploymentParam,
      OperationDeadline operationParam) {
    this(requestParam, deploymentParam, operationParam, null, null, null, null);
  }

  /** Construye una invocación con tope pedido y sin override. */
  public ResolvedModelInvocation(ModelInvocationRequest requestParam, ModelDeploymentSummary deploymentParam,
      OperationDeadline operationParam, Integer maxOutputTokensParam) {
    this(requestParam, deploymentParam, operationParam, maxOutputTokensParam, null, null, null);
  }

  /** Construye una invocación con tope explícito y sin esquema de salida. */
  public ResolvedModelInvocation(ModelInvocationRequest requestParam, ModelDeploymentSummary deploymentParam,
      OperationDeadline operationParam, Integer maxOutputTokensParam, Integer outputCapOverrideParam) {
    this(requestParam, deploymentParam, operationParam, maxOutputTokensParam, outputCapOverrideParam, null, null);
  }

  /** Valida que siempre haya pedido, despliegue y un tope positivo si se pide. */
  public ResolvedModelInvocation {
    if (request == null) {
      throw new IllegalArgumentException("request es obligatorio");
    }
    if (deployment == null) {
      throw new IllegalArgumentException("deployment es obligatorio");
    }
    if (maxOutputTokens != null && maxOutputTokens < 1) {
      throw new IllegalArgumentException("maxOutputTokens debe ser positivo");
    }
    if (outputCapOverride != null && outputCapOverride < 1) {
      throw new IllegalArgumentException("outputCapOverride debe ser positivo");
    }
  }

  /** @param credential credencial de la key del alumno
   * @return la misma invocación con esa credencial en vez de la del despliegue */
  public ResolvedModelInvocation withCredential(java.util.UUID credential) {
    return new ResolvedModelInvocation(request, deployment, operation, maxOutputTokens, outputCapOverride,
        responseSchema, credential);
  }

  /** @return clave normalizada del proveedor asociado al despliegue resuelto */
  public String providerKey() {
    return deployment.provider() != null ? deployment.provider().toLowerCase(Locale.ROOT) : "";
  }

  /** @return identificador del modelo configurado en el despliegue resuelto */
  public String modelId() {
    return deployment.modelId();
  }
}
