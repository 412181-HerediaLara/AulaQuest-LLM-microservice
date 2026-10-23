package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import ar.edu.utn.frc.tup.piv.llm.application.service.SyntheticGoldenSetProposalService;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.UUID;

// Frontera HTTP en snake_case del resultado de una propuesta sintetica. El
// golden set asistido suma error (solo si falló); las plantillas no lo usan.
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SyntheticProposalResponse(
    UUID id,
    String state,
    List<SyntheticCaseProposalResponse> items,
    String error) {

  /** @param source resultado interno del servicio
   * @return el DTO de frontera equivalente */
  public static SyntheticProposalResponse from(
      SyntheticGoldenSetProposalService.SyntheticProposalResult source) {
    return new SyntheticProposalResponse(
        source.id(),
        source.state(),
        source.items() == null
            ? null
            : source.items().stream().map(SyntheticCaseProposalResponse::from).toList(),
        null);
  }
}
