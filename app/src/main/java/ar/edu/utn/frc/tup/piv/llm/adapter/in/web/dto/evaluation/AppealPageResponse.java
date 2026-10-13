package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation;

import ar.edu.utn.frc.tup.piv.llm.application.model.AppealPage;
import java.util.List;

// Página del listado docente de apelaciones en el cable HTTP.
public record AppealPageResponse(List<AppealResponse> items, int total, int page, int size) {

  /** @param page página de apelaciones
   * @return el DTO de frontera equivalente */
  public static AppealPageResponse from(AppealPage page) {
    return new AppealPageResponse(
        page.items().stream().map(AppealResponse::from).toList(),
        page.total(),
        page.page(),
        page.size());
  }
}
