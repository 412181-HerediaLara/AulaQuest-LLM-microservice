package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeListPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeListPort.ChallengeSummary;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Lista los desafíos de una cohorte para que el docente elija cuál calibrar. */
@Service
public class ChallengeListService {
  /** Boundary hacia Desafíos. */
  private final ChallengeListPort challenges;

  /** @param challengesParam puerto de salida hacia Desafíos */
  public ChallengeListService(ChallengeListPort challengesParam) {
    this.challenges = challengesParam;
  }

  /**
   * @param courseCohortId cohorte cuyos desafíos se listan
   * @param caller docente que consulta
   * @return todos los desafíos de la cohorte, sin filtrar por estado
   */
  public List<ChallengeSummary> list(UUID courseCohortId, CallerIdentity caller) {
    return challenges.challengesOf(courseCohortId, caller);
  }
}
