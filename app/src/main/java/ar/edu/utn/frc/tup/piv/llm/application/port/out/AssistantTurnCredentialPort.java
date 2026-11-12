package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Credencial elegida para cada turno del asistente. Un turno que se reintenta
 * lee lo que quedó fijado y no vuelve a elegir. */
public interface AssistantTurnCredentialPort {
  /** @param organizationId organización
   * @param studentId alumno del turno
   * @param turnId id del turno
   * @return lo fijado para el turno, si ya se eligió */
  Optional<TurnCredential> find(UUID organizationId, UUID studentId, String turnId);

  /** Fija la credencial del turno si todavía no hay una.
   * @param turn credencial elegida
   * @return {@code true} si quedó fijada; {@code false} si ya había una (esa gana) */
  boolean insertIfAbsent(TurnCredential turn);

  // Credencial elegida para un turno: STUDENT o SYSTEM, con su modelo.
  record TurnCredential(UUID organizationId, String turnId, UUID studentId, UUID courseId, String credentialScope,
      UUID credentialId, String provider, String modelId, UUID deploymentId, Instant createdAt) { }
}
