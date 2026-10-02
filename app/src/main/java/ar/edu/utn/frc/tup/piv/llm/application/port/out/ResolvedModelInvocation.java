package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.TutorOperation;
import java.util.Locale;

/** Invocación de modelo con la asignación persistida ya resuelta por aplicación.
 *
 * @param request pedido neutral de aplicación
 * @param deployment despliegue persistido seleccionado para esta invocación
 * @param operation contexto de operación TUTOR, si corresponde */
public record ResolvedModelInvocation(
    ModelInvocationRequest request,
    ModelDeploymentSummary deployment,
    TutorOperation operation) {

  /** Construye una invocación legacy sin plazo global. */
  public ResolvedModelInvocation(ModelInvocationRequest requestParam, ModelDeploymentSummary deploymentParam) {
    this(requestParam, deploymentParam, null);
  }

  /** Valida que siempre haya pedido y despliegue. */
  public ResolvedModelInvocation {
    if (request == null) {
      throw new IllegalArgumentException("request es obligatorio");
    }
    if (deployment == null) {
      throw new IllegalArgumentException("deployment es obligatorio");
    }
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
