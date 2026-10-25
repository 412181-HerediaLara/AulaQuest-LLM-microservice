package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits.CreditResponses;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

/** Resultado histórico estable de una recarga, sin importes USD en el cable. */
public record CreditTopUpResponse(UUID id, String source,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("student_id") UUID studentId,
    String unit, @JsonProperty("policy_version") String policyVersion,
    CreditResponses.StudentAmount delta, CreditResponses.StudentAmount allocated,
    String reason, @JsonProperty("created_at") Instant createdAt) {
  /** Conserva el mismo id y fecha al repetir la Idempotency-Key. */
  public static CreditTopUpResponse from(IndividualBudgetPort.Credit credit) {
    return new CreditTopUpResponse(credit.id(), credit.source(), credit.course(), credit.student(),
        CreditPresentationPolicy.UNIT, CreditPresentationPolicy.VERSION,
        amount(credit.deltaUsd()), amount(credit.totalUsd()), credit.reason(), credit.createdAt());
  }

  private static CreditResponses.StudentAmount amount(BigDecimal usd) {
    var converted = CreditPresentationPolicy.convert(usd, RoundingMode.DOWN);
    return new CreditResponses.StudentAmount(converted.credits(), converted.exactCredits());
  }
}
