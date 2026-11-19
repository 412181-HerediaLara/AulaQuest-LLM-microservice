package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.CoursePoolSnapshot;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits.CreditResponses;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

// Capacidad distribuible, separada del saldo agregado de alumnos.
// market_sales_enabled (aditivo): cohorte en MANAGED y canal de Mercado
// habilitado.
public record CreditCoursePoolResponse(@JsonProperty("course_cohort_id") UUID courseCohortId,
    String unit, @JsonProperty("policy_version") String policyVersion, int version,
    boolean configured, @JsonProperty("as_of") Instant asOf, CreditResponses.StudentAmount total,
    CreditResponses.StudentAmount allocated,
    @JsonProperty("committed_outside_allocations") CreditResponses.StudentAmount committedOutsideAllocations,
    CreditResponses.StudentAmount available,
    @JsonProperty("distributable_credits") String distributableCredits,
    @JsonProperty("market_sales_enabled") boolean marketSalesEnabled) {

  /** Proyecta el snapshot canónico sin convertir importes en el navegador.
   * @param course cohorte
   * @param pool snapshot de la bolsa
   * @param marketSalesEnabled si Mercado puede vender Créditos de la cohorte
   * @return respuesta estable */
  public static CreditCoursePoolResponse from(UUID course, CoursePoolSnapshot pool, boolean marketSalesEnabled) {
    return new CreditCoursePoolResponse(course, CreditPresentationPolicy.UNIT, CreditPresentationPolicy.VERSION,
        pool.version(), pool.version() > 0, pool.asOf(), amount(pool.totalUsd(), RoundingMode.DOWN),
        amount(pool.allocatedUsd(), RoundingMode.DOWN),
        amount(pool.committedOutsideAllocationsUsd(), RoundingMode.DOWN),
        amount(pool.availableUsd(), RoundingMode.FLOOR),
        CreditPresentationPolicy.maximumWriteCredits(pool.distributableUsd()), marketSalesEnabled);
  }

  private static CreditResponses.StudentAmount amount(BigDecimal usd, RoundingMode mode) {
    var converted = CreditPresentationPolicy.convert(usd, mode);
    return new CreditResponses.StudentAmount(converted.credits(), converted.exactCredits());
  }
}
