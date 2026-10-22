package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.List;
import java.util.UUID;

/** Asignaciones que todavía apuntan a una key personal de un docente, de antes de
 * la decisión del 2026-10-21, para pasarlas a la key del sistema. */
public interface PersonalKeyOverridePort {
  /** @return cada uso de un modelo de key personal en las asignaciones */
  List<PersonalOverride> find();

  /** @param course curso
   * @param function función en minúscula
   * @return si había un evaluador anterior que limpiar */
  boolean clearPrevious(UUID course, String function);

  /** @param course curso
   * @param function función en minúscula
   * @param deploymentId respaldo a quitar
   * @return si estaba */
  boolean deleteBackup(UUID course, String function, UUID deploymentId);

  /** Dónde está el modelo de key personal. */
  enum Place {
    /** Principal de un curso. */
    COURSE_PRINCIPAL,
    /** Evaluador anterior de un curso, mientras el nuevo espera calibración. */
    COURSE_PREVIOUS,
    /** Respaldo del tutor de un curso. */
    COURSE_BACKUP,
    /** Asignación global, principal o respaldo: la tiene que corregir un ADMIN. */
    GLOBAL
  }

  /** @param place dónde está
   * @param course curso, o {@code null} si es global
   * @param function función en minúscula
   * @param deploymentId modelo de la key personal
   * @param owner docente dueño de la key
   * @param kind {@code chat} o {@code embedding} */
  record PersonalOverride(Place place, UUID course, String function, UUID deploymentId, UUID owner, String kind) { }
}
