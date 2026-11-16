package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.UUID;

/** Congela, al lanzar una calibración, la rúbrica y el golden set del borrador. */
public interface CalibrationLaunchPort {

  /** Publica rúbrica y golden set del borrador sin expirar la vigente.
   * @param courseId curso propietario del borrador
   * @param rubricVersionId versión de rúbrica del borrador
   * @param goldenSetVersionId versión de golden set del borrador
   * @param actor docente que lanza la calibración */
  void publishDraftVersions(UUID courseId, UUID rubricVersionId, UUID goldenSetVersionId, CallerIdentity actor);
}
