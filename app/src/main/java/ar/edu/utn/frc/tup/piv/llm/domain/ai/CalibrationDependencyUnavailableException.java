package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.UUID;

/**
 * No se pudo confirmar con Cursos si la cohorte tiene permiso de calibración
 * (caída, timeout o respuesta inválida). No habilita gasto y se informa como una
 * dependencia no disponible, no como un curso sin IA.
 */
public final class CalibrationDependencyUnavailableException extends RuntimeException {

  /** Versión de serialización, fija porque la clase no persiste estado. */
  private static final long serialVersionUID = 1L;

  /** Identificador de la cohorte cuyo permiso no se pudo verificar. */
  private final UUID cohortId;

  /** @param courseCohortIdParam identificador de la cohorte no verificada */
  public CalibrationDependencyUnavailableException(UUID courseCohortIdParam) {
    super("Calibration permission unavailable");
    this.cohortId = courseCohortIdParam;
  }

  /** @return identificador de la cohorte cuyo permiso no se pudo verificar */
  public UUID courseCohortId() {
    return cohortId;
  }
}
