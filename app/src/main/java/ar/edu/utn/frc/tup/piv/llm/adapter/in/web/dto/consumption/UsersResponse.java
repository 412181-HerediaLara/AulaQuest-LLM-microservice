package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.CoursePoolAmounts;
import ar.edu.utn.frc.tup.piv.llm.application.model.UserConsumptionResult;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionRole;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UserQuery;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

// Consumo y dinero por profesor o por alumno, solo para el administrador.
/** @param role rol consultado
 * @param includeNonAi si cuenta el consumo de cursos sin IA
 * @param estimated siempre verdadero: el costo es una estimacion
 * @param items una fila por usuario y curso, de mayor a menor consumo
 * @param coursePools bolsa de cada curso que aparece en la pagina
 * @param page posicion de la pagina */
public record UsersResponse(
    ConsumptionRole role,
    @JsonProperty("include_non_ai") boolean includeNonAi,
    boolean estimated,
    List<UserItemResponse> items,
    @JsonProperty("course_pools") List<CoursePoolItem> coursePools,
    PageInfo page) {

  /** @param query consulta ya validada
   * @param result pagina de usuarios y bolsa de cada curso
   * @return la respuesta de cable */
  public static UsersResponse of(UserQuery query, UserConsumptionResult result) {
    boolean professor = query.role() == ConsumptionRole.PROFESSOR;
    return new UsersResponse(
        query.role(),
        query.includeNonAi(),
        true,
        result.page().items().stream().map(item -> UserItemResponse.from(item, professor)).toList(),
        result.pools().entrySet().stream()
            .map(entry -> new CoursePoolItem(entry.getKey(), CoursePoolAmounts.of(entry.getValue())))
            .toList(),
        PageInfo.of(query.page(), query.size(), result.page().totalItems()));
  }
}
