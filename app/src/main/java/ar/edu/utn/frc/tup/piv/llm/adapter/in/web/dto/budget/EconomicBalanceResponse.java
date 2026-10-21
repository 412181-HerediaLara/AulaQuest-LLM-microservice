package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicMoney;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Instant;
import java.util.UUID;

/** @param courseCohortId cohorte autorizada
 * @param studentId alumno
 * @param amounts saldo financiero, no consumo físico informativo
 * @param state estado y versión observados */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record EconomicBalanceResponse(@JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("student_id") UUID studentId, @JsonUnwrapped Amounts amounts, @JsonUnwrapped State state) {
  /** @param course cohorte
   * @param student alumno
   * @param snapshot saldo consistente
   * @param mode modalidad efectiva
   * @return DTO de campos planos, sin convertir a float */
  public static EconomicBalanceResponse from(UUID course, UUID student, IndividualBudgetPort.Snapshot snapshot, String mode) {
    var balance = snapshot.balance();
    var amounts = new Amounts(EconomicMoney.format(balance.allocatedUsd()), EconomicMoney.format(balance.historicalDebitUsd()),
        EconomicMoney.format(balance.settledUsd()), EconomicMoney.format(balance.reservedUsd()),
        EconomicMoney.format(balance.availableUsd()));
    return new EconomicBalanceResponse(course, student, amounts,
        new State(snapshot.initialization().status(), mode, snapshot.allocationVersion(), snapshot.queriedAt()));
  }

  /** @param allocatedUsd crédito vigente
   * @param historicalDebitUsd histórico conciliado
   * @param settledUsd liquidaciones netas prospectivas
   * @param reservedUsd compromisos pendientes
   * @param availableUsd disponible, admite deuda tardía */
  public record Amounts(@JsonProperty("allocated_usd") String allocatedUsd,
      @JsonProperty("historical_debit_usd") String historicalDebitUsd, @JsonProperty("settled_usd") String settledUsd,
      @JsonProperty("reserved_usd") String reservedUsd, @JsonProperty("available_usd") String availableUsd) { }

  /** @param initializationStatus inicialización o pendiente de bolsa
   * @param enforcement modalidad efectiva
   * @param allocationVersion última asignación, o null
   * @param queriedAt reloj DB */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record State(@JsonProperty("initialization_status") String initializationStatus, String enforcement,
      @JsonProperty("allocation_version") UUID allocationVersion, @JsonProperty("queried_at") Instant queriedAt) { }
}
