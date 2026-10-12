package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.model.UserConsumption;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.UUID;

/** Consumo de un usuario en un curso. Solo UUID: el nombre lo resuelve el front.
 * @param userId usuario
 * @param courseCohortId curso-cohorte
 * @param amounts asignado, consumido y restante, al nivel del item
 * @param volume llamadas y tokens, al nivel del item */
public record UserItemResponse(
    @JsonProperty("user_id") UUID userId,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonUnwrapped UserAmounts amounts,
    @JsonUnwrapped UserVolume volume) {

  /** @param item consumo exacto del usuario
   * @param professor si es profesor, que no recibe dinero asignado
   * @return el item en formato de cable */
  public static UserItemResponse from(UserConsumption item, boolean professor) {
    return new UserItemResponse(
        item.userId(),
        item.courseCohortId(),
        UserAmounts.of(item, professor),
        new UserVolume(item.calls(), item.tokens()));
  }
}
