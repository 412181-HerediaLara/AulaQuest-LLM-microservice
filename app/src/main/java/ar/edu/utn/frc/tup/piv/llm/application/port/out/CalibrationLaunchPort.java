package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.UUID;

/** Congela, al lanzar una calibración desde un borrador, la rúbrica y el golden set del borrador. */
public interface CalibrationLaunchPort {

  /** Publica la versión de rúbrica y la del golden set si todavía están en borrador. Sin expirar la calibración
   * vigente del curso. Corre en la transacción del lanzamiento: si la corrida no se crea, no se publica nada.
   * @param courseId curso propietario del borrador
   * @param rubricVersionId versión de rúbrica (pack) del borrador
   * @param goldenSetVersionId versión de golden set del borrador
   * @param actor docente que lanza la calibración
   */
  void publishDraftVersions(UUID courseId, UUID rubricVersionId, UUID goldenSetVersionId, CallerIdentity actor);
}
