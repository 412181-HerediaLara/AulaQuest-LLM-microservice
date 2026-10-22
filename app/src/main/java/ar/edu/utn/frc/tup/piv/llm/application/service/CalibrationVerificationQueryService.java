package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationRepository;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Course scoped query for verification state and its safe result projection. */
@Service
public class CalibrationVerificationQueryService {
  /** Durable verification repository. */
  private final VerificationRepository repository;

  /** Creates the query service.
   * @param repositoryParam durable verification repository */
  public CalibrationVerificationQueryService(VerificationRepository repositoryParam) {
    this.repository = repositoryParam;
  }

  /** Returns a verification only when it belongs to the requested cohort.
   * @param courseCohortId owning cohort
   * @param verificationId requested window
   * @return state and safe result projection */
  @Transactional(readOnly = true)
  public VerificationRepository.VerificationDetails get(UUID courseCohortId, UUID verificationId) {
    return repository.findVerificationDetails(courseCohortId, verificationId)
        .orElseThrow(() -> CatalogCodes.calibrationConflict(CatalogCodes.VERIFICATION_NOT_FOUND,
            Map.of("courseCohortId", courseCohortId, "verificationId", verificationId)));
  }
}
