package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.Objects;
import java.util.UUID;

/** El deployment que resolvió la capa de aplicación no se puede invocar: no
 * existe o su credencial no está activa. Lleva solo metadata segura (el motivo y
 * el id del deployment) para que quien difiere una evaluación pueda registrar
 * por qué sin registrar ningún mensaje. */
public class ResolvedDeploymentUnavailableException extends ModelUnavailableException {
  private static final long serialVersionUID = 1L;

  /** Por qué no se puede invocar el deployment resuelto. */
  public enum Reason {
    /** El deployment ya no existe. */
    DEPLOYMENT_MISSING,
    /** La credencial del deployment falta o no está activa. */
    CREDENTIAL_INACTIVE
  }

  /** Motivo de la falla. */
  private final Reason failureReason;
  /** Deployment que se intentó invocar. */
  private final UUID unavailableDeployment;

  /** @param reasonParam motivo de la falla
   * @param deploymentIdParam deployment que se intentó invocar */
  public ResolvedDeploymentUnavailableException(Reason reasonParam, UUID deploymentIdParam) {
    super(Objects.requireNonNull(reasonParam, "reason") == Reason.DEPLOYMENT_MISSING
        ? "El deployment resuelto no está disponible"
        : "La credencial del deployment no está activa");
    this.failureReason = reasonParam;
    this.unavailableDeployment = deploymentIdParam;
  }

  /** @return motivo de la falla */
  public Reason reason() {
    return failureReason;
  }

  /** @return deployment que se intentó invocar */
  public UUID deploymentId() {
    return unavailableDeployment;
  }
}
