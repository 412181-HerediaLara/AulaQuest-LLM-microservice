package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits.CreditResponses;
import ar.edu.utn.frc.tup.piv.llm.application.model.AllocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/** Resultado del comando absoluto, expresado exclusivamente en Créditos. */
public record CreditAssignmentResponse(
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("student_id") UUID studentId,
    String unit,
    @JsonProperty("policy_version") String policyVersion,
    CreditResponses.StudentAmount allocated,
    @JsonProperty("course_pool") Pool coursePool) {
  /** Convierte únicamente el resultado confirmado, sin recalcular el ledger. */
  public static CreditAssignmentResponse from(UUID course, AllocationResult result) {
    var student = result.students().getFirst();
    var pool = result.pool();
    return new CreditAssignmentResponse(course, student.studentId(), CreditPresentationPolicy.UNIT,
        CreditPresentationPolicy.VERSION, amount(student.allocatedUsd()),
        new Pool(amount(pool.totalUsd()), amount(pool.allocatedUsd()), amount(pool.availableUsd())));
  }

  private static CreditResponses.StudentAmount amount(BigDecimal usd) {
    var converted = CreditPresentationPolicy.convert(usd, RoundingMode.DOWN);
    return new CreditResponses.StudentAmount(converted.credits(), converted.exactCredits());
  }

  /** Bolsa de cohorte después de la operación, no saldo individual. */
  public record Pool(CreditResponses.StudentAmount total, CreditResponses.StudentAmount allocated,
      CreditResponses.StudentAmount available) { }
}
