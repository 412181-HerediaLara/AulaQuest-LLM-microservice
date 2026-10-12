package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.CoursePoolAmounts;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.UUID;

/** Bolsa de un curso que aparece en la pagina.
 * @param courseCohortId curso-cohorte
 * @param amounts total, asignado y disponible, al nivel del item */
public record CoursePoolItem(
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonUnwrapped CoursePoolAmounts amounts) { }
