package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeListPort.ChallengeSummary;
import java.util.UUID;

/**
 * Desafío de la cohorte tal como lo ve el docente.
 * @param id identificador del desafío
 * @param title título visible
 * @param status estado informado por Desafíos (p. ej. PUBLISHED, DRAFT, ARCHIVED)
 */
public record ChallengeResponse(UUID id, String title, String status) {

  /**
   * @param summary desafío informado por Desafíos
   * @return su representación HTTP
   */
  public static ChallengeResponse from(ChallengeSummary summary) {
    return new ChallengeResponse(summary.id(), summary.title(), summary.status());
  }
}
