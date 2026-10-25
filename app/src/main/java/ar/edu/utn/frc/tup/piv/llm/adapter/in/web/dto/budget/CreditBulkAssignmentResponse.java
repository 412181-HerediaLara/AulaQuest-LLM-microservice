package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits.CreditResponses;
import ar.edu.utn.frc.tup.piv.llm.application.model.AllocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

/** Resultado atómico del reparto a varios alumnos, sin importes USD.
 * @param courseCohortId cohorte
 * @param unit unidad visible
 * @param policyVersion versión de conversión
 * @param items asignaciones por alumno
 * @param coursePool bolsa resultante */
public record CreditBulkAssignmentResponse(@JsonProperty("course_cohort_id") UUID courseCohortId,
    String unit, @JsonProperty("policy_version") String policyVersion,
    List<Item> items, @JsonProperty("course_pool") CreditAssignmentResponse.Pool coursePool) {
  /** Proyecta el mismo resultado canónico del comando de reparto. */
  public static CreditBulkAssignmentResponse from(UUID course, AllocationResult result) {
    var pool = result.pool();
    var items = result.students().stream()
        .map(student -> new Item(student.studentId(), amount(student.allocatedUsd())))
        .toList();
    return new CreditBulkAssignmentResponse(course, CreditPresentationPolicy.UNIT, CreditPresentationPolicy.VERSION,
        items, new CreditAssignmentResponse.Pool(amount(pool.totalUsd()), amount(pool.allocatedUsd()),
            amount(pool.availableUsd())));
  }

  private static CreditResponses.StudentAmount amount(java.math.BigDecimal usd) {
    return CreditResponses.studentAmount(usd, RoundingMode.DOWN);
  }

  /** @param studentId alumno
   * @param allocated asignación absoluta resultante */
  public record Item(@JsonProperty("student_id") UUID studentId, CreditResponses.StudentAmount allocated) { }
}
