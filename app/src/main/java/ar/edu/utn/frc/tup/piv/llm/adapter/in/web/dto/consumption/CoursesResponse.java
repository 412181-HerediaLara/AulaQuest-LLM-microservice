package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.model.UserConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.UserConsumptionPage;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UserQuery;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;
import java.util.UUID;

/** Consumo de los estudiantes agrupado por cohorte.
 * @param items cohortes de esta página
 * @param page posición y total de cohortes */
public record CoursesResponse(List<Item> items, PageInfo page) {

  /** @param query página pedida
   * @param result consumo agregado
   * @return respuesta sin identidades de estudiantes */
  public static CoursesResponse of(UserQuery query, UserConsumptionPage result) {
    return new CoursesResponse(result.items().stream().map(Item::from).toList(),
        PageInfo.of(query.page(), query.size(), result.totalItems()));
  }

  /** @param courseCohortId identificador de la cohorte
   * @param amounts montos agregados
   * @param volume volumen agregado */
  public record Item(@JsonProperty("course_cohort_id") UUID courseCohortId,
      @JsonUnwrapped UserAmounts amounts, @JsonUnwrapped UserVolume volume) {
    private static Item from(UserConsumption row) {
      return new Item(row.courseCohortId(), UserAmounts.of(row, false), new UserVolume(row.calls(), row.tokens()));
    }
  }
}
