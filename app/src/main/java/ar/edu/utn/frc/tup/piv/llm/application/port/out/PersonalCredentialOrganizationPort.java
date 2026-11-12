package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Keys personales que todavía no tienen organización (V226). */
public interface PersonalCredentialOrganizationPort {
  /** Toma, con {@code FOR UPDATE SKIP LOCKED} dentro de la transacción en
   * curso, keys USER activas sin organización y sin activaciones habilitadas,
   * en orden (creación, id) y estrictamente después de {@code after}.
   * @param limit máximo de keys
   * @param after última key vista en la corrida, o {@code null} para empezar
   * @return las keys tomadas */
  List<Unassigned> lockUnassigned(int limit, Unassigned after);

  /** @param credentialId key personal
   * @param organizationId organización a asignarle
   * @return si se asignó; {@code false} si ya tenía una (el job es idempotente) */
  boolean assign(UUID credentialId, UUID organizationId);

  /** @param credentialId key personal
   * @param ownerUserId docente dueño
   * @param createdAt alta de la key, parte del cursor */
  record Unassigned(UUID credentialId, UUID ownerUserId, Instant createdAt) { }
}
