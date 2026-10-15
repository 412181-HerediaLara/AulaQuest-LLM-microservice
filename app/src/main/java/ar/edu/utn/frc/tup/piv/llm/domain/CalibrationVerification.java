package ar.edu.utn.frc.tup.piv.llm.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Ventana inmutable de verificación.
 * @param identity claves de la ventana
 * @param request origen y datos del solicitante
 * @param state estado
 * @param requestedAt solicitud
 */
public record CalibrationVerification(
    Identity identity,
    RequestOrigin request,
    Status state,
    Instant requestedAt) {

  /** Valida los campos obligatorios y el motivo manual. */
  public CalibrationVerification {
    Objects.requireNonNull(identity, "identity is required");
    Objects.requireNonNull(request, "request is required");
    Objects.requireNonNull(state, "state is required");
    Objects.requireNonNull(requestedAt, "requestedAt is required");
  }

  /** @return ID de la ventana */
  public UUID verificationId() {
    return identity.verificationId();
  }

  /** @return cohorte asociada */
  public UUID courseCohortId() {
    return identity.courseCohortId();
  }

  /** @return activación asociada */
  public UUID activationId() {
    return identity.activationId();
  }

  /** @return deployment observado */
  public UUID deploymentId() {
    return identity.deploymentId();
  }

  /** @return clave de ventana */
  public String windowKey() {
    return identity.windowKey();
  }

  /** @return origen de la solicitud */
  public Origin origin() {
    return request.origin();
  }

  /** @return usuario solicitante, si aplica */
  public UUID requestedByUserId() {
    return request.requestedByUserId();
  }

  /** @return motivo manual, si aplica */
  public String reason() {
    return request.reason();
  }

  /** Devuelve una copia en el estado destino o rechaza una transición inválida.
   * @param target estado solicitado
   * @return nueva verificación en el estado destino
   * @throws IllegalStateException si el estado actual no admite el destino */
  public CalibrationVerification transitionTo(Status target) {
    Objects.requireNonNull(target, "target is required");
    boolean allowed = switch (state) {
      case QUEUED -> switch (target) {
        case RUNNING, CANCELLED -> true;
        case QUEUED, PASSED, FAILED_TOLERANCE, FAILED_OPERATIONAL -> false;
      };
      case RUNNING -> switch (target) {
        case PASSED, FAILED_TOLERANCE, FAILED_OPERATIONAL, CANCELLED -> true;
        case QUEUED, RUNNING -> false;
      };
      case PASSED, FAILED_TOLERANCE, FAILED_OPERATIONAL, CANCELLED -> switch (target) {
        case QUEUED, RUNNING, PASSED, FAILED_TOLERANCE, FAILED_OPERATIONAL, CANCELLED -> false;
      };
    };
    if (!allowed) {
      throw new IllegalStateException("Invalid verification transition: " + state + " -> " + target);
    }
    return new CalibrationVerification(
        identity, request, target, requestedAt);
  }

  /** Claves de identidad persistidas para una ventana.
   * @param verificationId ID
   * @param courseCohortId cohorte
   * @param activationId activación
   * @param deploymentId deployment
   * @param windowKey clave
   */
  public record Identity(
      UUID verificationId, UUID courseCohortId, UUID activationId, UUID deploymentId,
      String windowKey) {
    /** Valida las claves obligatorias. */
    public Identity {
      Objects.requireNonNull(verificationId, "verificationId is required");
      Objects.requireNonNull(courseCohortId, "courseCohortId is required");
      Objects.requireNonNull(activationId, "activationId is required");
      Objects.requireNonNull(windowKey, "windowKey is required");
    }
  }

  /** Datos de origen de una solicitud.
   * @param origin origen de la ventana
   * @param requestedByUserId solicitante, si es manual
   * @param reason motivo obligatorio para solicitudes manuales
   */
  public record RequestOrigin(Origin origin, UUID requestedByUserId, String reason) {
    /** @param origin origen de la ventana
     * @param requestedByUserId solicitante, si es manual
     * @param reason motivo obligatorio para solicitudes manuales */
    public RequestOrigin {
      Objects.requireNonNull(origin, "origin is required");
      if (origin == Origin.MANUAL && (reason == null || reason.isBlank())) {
        throw new IllegalArgumentException("manual verification requires a reason");
      }
    }
  }

  /** Origen de una solicitud de verificación. */
  public enum Origin {
    /** Ventana creada por la política temporal. */
    SCHEDULED,
    /** Ventana solicitada explícitamente por un usuario. */
    MANUAL
  }

  /** Estados permitidos para una ventana de verificación. */
  public enum Status {
    /** En espera de ser reclamada. */
    QUEUED,
    /** Ejecución actualmente reclamada. */
    RUNNING,
    /** Verificación completada dentro de la tolerancia. */
    PASSED,
    /** Verificación completada fuera de la tolerancia. */
    FAILED_TOLERANCE,
    /** Verificación no completada por un fallo operativo. */
    FAILED_OPERATIONAL,
    /** Ventana cancelada antes de completar. */
    CANCELLED
  }
}
