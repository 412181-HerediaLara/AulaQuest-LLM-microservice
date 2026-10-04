package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import ar.edu.utn.frc.tup.piv.llm.application.service.SyntheticGoldenSetProposalService;
import java.util.List;
import java.util.UUID;

/** Frontera HTTP en snake_case de
 * {@code SyntheticGoldenSetProposalService.SyntheticProposalResult}: resultado
 * de una propuesta de casos sintéticos sin exponer el tipo de {@code
 * application}. */
public record SyntheticProposalResponse(
    UUID id,
    String state,
    List<SyntheticCaseProposalResponse> items) {

  /** @param source resultado interno del servicio
   * @return el DTO de frontera equivalente */
  public static SyntheticProposalResponse from(
      SyntheticGoldenSetProposalService.SyntheticProposalResult source) {
    return new SyntheticProposalResponse(
        source.id(),
        source.state(),
        source.items() == null
            ? null
            : source.items().stream().map(SyntheticCaseProposalResponse::from).toList());
  }
}
