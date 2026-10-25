package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits.CreditResponses;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

/** @param audit identidad y auditoría del asiento
 * @param scope cuenta y política de presentación
 * @param delta incremento aplicado
 * @param allocated asignación total resultante */
public record CreditTopUpResponse(@JsonUnwrapped Audit audit, @JsonUnwrapped Scope scope,
    CreditResponses.StudentAmount delta, CreditResponses.StudentAmount allocated) {
  /** Conserva el mismo id y fecha al repetir la Idempotency-Key. */
  public static CreditTopUpResponse from(IndividualBudgetPort.Credit credit) {
    return new CreditTopUpResponse(new Audit(credit.id(), credit.source(), credit.reason(), credit.createdAt()),
        new Scope(credit.course(), credit.student(), CreditPresentationPolicy.UNIT, CreditPresentationPolicy.VERSION),
        amount(credit.deltaUsd()), amount(credit.totalUsd()));
  }

  private static CreditResponses.StudentAmount amount(BigDecimal usd) {
    var converted = CreditPresentationPolicy.convert(usd, RoundingMode.DOWN);
    return new CreditResponses.StudentAmount(converted.credits(), converted.exactCredits());
  }

  /** @param id identidad estable del asiento
   * @param source origen de la recarga
   * @param reason motivo
   * @param createdAt fecha persistida */
  public record Audit(UUID id, String source, String reason,
      @JsonProperty("created_at") Instant createdAt) { }

  /** @param courseCohortId cohorte
   * @param studentId alumno
   * @param unit unidad visible
   * @param policyVersion versión de conversión */
  public record Scope(@JsonProperty("course_cohort_id") UUID courseCohortId,
      @JsonProperty("student_id") UUID studentId, String unit,
      @JsonProperty("policy_version") String policyVersion) { }
}
