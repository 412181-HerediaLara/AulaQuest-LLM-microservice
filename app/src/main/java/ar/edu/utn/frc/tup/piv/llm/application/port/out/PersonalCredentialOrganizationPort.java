package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.List;
import java.util.UUID;

/** Keys personales que todavía no tienen organización (V221). */
public interface PersonalCredentialOrganizationPort {
  /** Toma, con {@code FOR UPDATE SKIP LOCKED} dentro de la transacción en
   * curso, keys USER activas sin organización y sin activaciones habilitadas.
   * @param limit máximo de keys
   * @return las keys tomadas */
  List<Unassigned> lockUnassigned(int limit);

  /** @param credentialId key personal
   * @param organizationId organización a asignarle
   * @return si se asignó; {@code false} si ya tenía una (el job es idempotente) */
  boolean assign(UUID credentialId, UUID organizationId);

  /** @param credentialId key personal
   * @param ownerUserId docente dueño */
  record Unassigned(UUID credentialId, UUID ownerUserId) { }
}
