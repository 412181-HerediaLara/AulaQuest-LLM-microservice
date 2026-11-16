package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.List;
import java.util.UUID;

/** Baja de las activaciones de la key personal cuando el docente deja de poder
 * escribir en el curso (baja lógica, evento AUTO_DEACTIVATED). */
public interface PersonalKeyMembershipPort {
  /** El docente dejó de poder escribir en el curso: sus activaciones habilitadas
   * ahí se desactivan. Idempotente.
   * @param owner docente dueño de las activaciones
   * @param course curso
   * @param cause causa, queda como motivo de la baja
   * @return cuántas había habilitadas */
  int deactivateByMembership(UUID owner, UUID course, String cause);

  /** @return las activaciones habilitadas de todos los cursos (para reconciliar) */
  List<Enabled> listEnabled();

  /** Desactiva una activación habilitada (AUTO_DEACTIVATED); si otro proceso
   * la tiene tomada, la saltea.
   * @param id activación
   * @param cause causa, queda como motivo de la baja
   * @return si estaba habilitada y la desactivó */
  boolean deactivateEnabled(UUID id, String cause);

  /** @param id activación
   * @param organization organización del curso
   * @param owner docente dueño
   * @param course curso
   * @param function función de la key personal */
  record Enabled(UUID id, UUID organization, UUID owner, UUID course, String function) { }
}
