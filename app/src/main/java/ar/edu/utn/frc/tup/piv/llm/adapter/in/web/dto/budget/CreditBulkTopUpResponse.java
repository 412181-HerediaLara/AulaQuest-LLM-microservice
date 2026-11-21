package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.BulkTopUpResult;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits.CreditResponses;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

// Resultado confirmado y repetible de la recarga de varios alumnos.
public record CreditBulkTopUpResponse(@JsonProperty("operation_id") UUID operationId,
    @JsonProperty("course_cohort_id") UUID courseCohortId, String unit,
    @JsonProperty("policy_version") String policyVersion,
    @JsonProperty("total_delta") CreditResponses.StudentAmount totalDelta,
    List<CreditTopUpResponse> items,
    @JsonProperty("course_pool") CreditCoursePoolResponse coursePool) {

  /** Proyecta un resultado durable; los saldos individuales se consultan aparte.
   * @param result lote confirmado
   * @param marketSalesEnabled si Mercado puede vender Créditos de la cohorte
   * @return respuesta estable */
  public static CreditBulkTopUpResponse from(BulkTopUpResult result, boolean marketSalesEnabled) {
    BigDecimal total = result.items().stream().map(item -> item.deltaUsd()).reduce(BigDecimal.ZERO, BigDecimal::add);
    var delta = CreditPresentationPolicy.convert(total, RoundingMode.DOWN);
    return new CreditBulkTopUpResponse(result.operationId(), result.course(), CreditPresentationPolicy.UNIT,
        CreditPresentationPolicy.VERSION, new CreditResponses.StudentAmount(delta.credits(), delta.exactCredits()),
        result.items().stream().map(CreditTopUpResponse::from).toList(),
        CreditCoursePoolResponse.from(result.course(), result.pool(), marketSalesEnabled));
  }
}
