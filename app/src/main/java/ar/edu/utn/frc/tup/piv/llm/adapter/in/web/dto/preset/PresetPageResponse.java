package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetPage;
import java.util.List;

// DTO de frontera HTTP para PresetPage; componentes en snake_case.
public record PresetPageResponse(
    List<PresetSummaryResponse> items, int total, int page, int size) {

  /**
   * @param presetPage página de plantillas comunitarias visibles.
   * @return el DTO de frontera con los nombres de cable en snake_case.
   */
  public static PresetPageResponse from(PresetPage presetPage) {
    return new PresetPageResponse(
        presetPage.items().stream().map(PresetSummaryResponse::from).toList(),
        presetPage.total(),
        presetPage.page(),
        presetPage.size());
  }
}
