package ar.edu.utn.frc.tup.piv.llm.application;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ChallengeEnablementDisabledException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeEnablementPort;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Fail-closed challenge enablement adapter for default and production.
 *
 * <p>No HTTP or event contract for the owning challenge service exists in the
 * repository yet. This adapter deliberately performs no local assignment and
 * rejects the operation until that contract is documented and implemented.
 */
@Component
@Profile({"default", "prod"})
public final class DisabledChallengeEnablementAdapter implements ChallengeEnablementPort {

  /** Creates the fail-closed adapter; only Spring instantiates it. */
  DisabledChallengeEnablementAdapter() {
    // Nothing to initialize: every call is rejected.
  }

  /**
   * Rejects enablement without mutating local calibration assignments.
   *
   * @param challengeId id of the challenge that would be enabled
   * @param courseId id of the course/cohort that would receive the challenge
   * @throws ChallengeEnablementDisabledException always, until the external
   *     contract is available
   */
  @Override
  public void enable(UUID challengeId, UUID courseId) {
    throw new ChallengeEnablementDisabledException();
  }
}
