package ar.edu.utn.frc.tup.piv.llm.application;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ChallengeCalibrationAssignmentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeEnablementPort;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Mock replacement for challenges-service until its event/HTTP contract is
 * available. */
@Component
@Profile({"default", "dev", "test"})
public class MockChallengeEnablementAdapter implements ChallengeEnablementPort {
  /** Repositorio de asignaciones calibración↔desafío usado para habilitar el
   * desafío. */
  private final ChallengeCalibrationAssignmentRepository assignments;

  /** @param a repositorio de asignaciones de calibración a desafíos */
  public MockChallengeEnablementAdapter(ChallengeCalibrationAssignmentRepository a) {
    assignments = a;
  }

  /** Habilita un desafío para un curso asignándole su calibración activa
   * vigente.
   * @param challenge id del desafío a habilitar
   * @param course id del curso/cohorte
   * @throws IllegalStateException si el curso no tiene calibración activa */
  @Override
  @Transactional
  public void enable(UUID challenge, UUID course) {
    if (!assignments.assignActive(challenge, course)) {
      throw new IllegalStateException(
          "No existe calibración activa válida para habilitar el desafío");
    }
  }
}
