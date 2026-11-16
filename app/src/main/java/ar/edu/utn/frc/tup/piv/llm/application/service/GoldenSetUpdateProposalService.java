package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetUpdateProposalPort;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetUpdateProposal;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Propuestas de actualización de golden set pendientes de revisión docente. */
@Service
public class GoldenSetUpdateProposalService {
  /** Repositorio de propuestas de actualización de golden set por curso. */
  private final GoldenSetUpdateProposalPort proposals;

  /** @param proposalsParam repositorio de propuestas de actualización
   * @param expirationsParam servicio de expiración de calibraciones */
  public GoldenSetUpdateProposalService(
      GoldenSetUpdateProposalPort proposalsParam,
      CalibrationExpirationService expirationsParam) {
    this.proposals = proposalsParam;
  }

  /** @param courseId id del curso/cohorte
   * @return propuestas de actualización de golden set pendientes */
  @Transactional(readOnly = true)
  public List<GoldenSetUpdateProposal> pendingForCourse(UUID courseId) {
    return proposals.pendingForCourse(courseId);
  }
}
