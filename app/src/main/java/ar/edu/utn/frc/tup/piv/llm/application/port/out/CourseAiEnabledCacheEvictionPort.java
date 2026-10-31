package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.UUID;

/** Permite invalidar el estado de IA cacheado de una cohorte. */
public interface CourseAiEnabledCacheEvictionPort {
  /** Descarta el estado conocido de una cohorte.
   * @param courseCohortIdParam identificador de la cohorte, o null */
  void evict(UUID courseCohortIdParam);
}
