package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import ar.edu.utn.frc.tup.piv.llm.application.model.CourseBudgetEntry;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;

/** Quien fijo el total vigente y cuando; vacio si el curso no tiene bolsa.
 * @param updatedBy administrador que lo fijo, solo su identificador
 * @param updatedAt instante en UTC */
public record BudgetUpdate(
    @JsonProperty("updated_by") UUID updatedBy,
    @JsonProperty("updated_at") Instant updatedAt) {

  /** @param entry total vigente, o {@code null}
   * @return quien y cuando lo fijo */
  public static BudgetUpdate from(CourseBudgetEntry entry) {
    return entry == null
        ? new BudgetUpdate(null, null)
        : new BudgetUpdate(entry.createdBy(), entry.createdAt());
  }
}
