package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Credencial elegida para cada turno del asistente. Un turno que se reintenta
 * lee lo que quedó fijado y no vuelve a elegir. El turno se identifica por
 * organización, alumno, intento y turno. */
public interface AssistantTurnCredentialPort {
  /** Serializa la decisión de un turno: toma un lock de la transacción en curso sobre la
   * identidad del turno y lo suelta al terminar la transacción. Debe llamarse dentro de una.
   * @param organizationId organización
   * @param studentId alumno del turno
   * @param attemptId intento
   * @param turnId id del turno */
  void lockTurn(UUID organizationId, UUID studentId, UUID attemptId, String turnId);

  /** @param organizationId organización
   * @param studentId alumno del turno
   * @param attemptId intento del turno
   * @param turnId id del turno
   * @return lo fijado para ese turno de ese intento, si ya se eligió */
  Optional<TurnCredential> find(UUID organizationId, UUID studentId, UUID attemptId, String turnId);

  /** @param organizationId organización
   * @param studentId alumno del turno
   * @param turnId id del turno
   * @return lo fijado para el turno sin intento (filas previas), si ya se eligió */
  default Optional<TurnCredential> find(UUID organizationId, UUID studentId, String turnId) {
    return find(organizationId, studentId, null, turnId);
  }

  /** Fija la credencial del turno si todavía no hay una.
   * @param turn credencial elegida
   * @return {@code true} si quedó fijada; {@code false} si ya había una (esa gana) */
  boolean insertIfAbsent(TurnCredential turn);

  // Credencial elegida para un turno: STUDENT o SYSTEM, con su modelo y despliegue reales.
  // secretVersion es la versión del secreto con la que empezó el turno (solo STUDENT).
  record TurnCredential(UUID organizationId, String turnId, UUID studentId, UUID courseId, String credentialScope,
      UUID credentialId, String provider, String modelId, UUID deploymentId, Instant createdAt, UUID attemptId,
      Integer secretVersion, String keyRole, String nextTurnSource, String skippedKeys) {
    /** Fila sin intento, versión de secreto, rol ni anotaciones de la cadena. */
    public TurnCredential(UUID organizationId, String turnId, UUID studentId, UUID courseId, String credentialScope,
        UUID credentialId, String provider, String modelId, UUID deploymentId, Instant createdAt) {
      this(organizationId, turnId, studentId, courseId, credentialScope, credentialId, provider, modelId,
          deploymentId, createdAt, null, null, null, null, null);
    }
  }
}
