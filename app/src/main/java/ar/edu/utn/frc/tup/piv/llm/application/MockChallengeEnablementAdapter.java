package ar.edu.utn.frc.tup.piv.llm.application;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeCalibrationAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeEnablementPort;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Mock replacement for the owning challenge service in dev and test only.
 * The external enablement contract is not available yet. */
@Component
@Profile({"dev", "test"})
public class MockChallengeEnablementAdapter implements ChallengeEnablementPort {
  /** Calibration-to-challenge assignment repository used by the mock. */
  private final ChallengeCalibrationAssignmentPort assignments;

  /** @param a calibration-to-challenge assignment repository */
  public MockChallengeEnablementAdapter(ChallengeCalibrationAssignmentPort a) {
    assignments = a;
  }

  /** Enables a challenge by assigning its active calibration.
   * @param challenge id of the challenge to enable
   * @param course id of the course/cohort
   * @throws IllegalStateException if the course has no active calibration */
  @Override
  @Transactional
  public void enable(UUID challenge, UUID course) {
    if (!assignments.assignActive(challenge, course)) {
      throw new IllegalStateException(
          "No existe calibración activa válida para habilitar el desafío");
    }
  }
}
