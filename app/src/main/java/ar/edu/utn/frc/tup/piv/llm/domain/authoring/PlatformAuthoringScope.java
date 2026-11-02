package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.UUID;

/** Curso-cohorte simbólico de lo que arma el admin para toda la plataforma:
 * dueño de trabajos, bloqueo y gasto de IA institucional. */
public final class PlatformAuthoringScope {
  /** Identificador nulo; ningún curso real lo usa. */
  public static final UUID ID = new UUID(0L, 0L);

  private PlatformAuthoringScope() {
  }

  /** @param courseCohortId curso-cohorte a revisar
   * @return si es el de la plataforma */
  public static boolean isPlatform(UUID courseCohortId) {
    return ID.equals(courseCohortId);
  }
}
