package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicMoney;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.UUID;

/** Contrato financiero nuevo; no redefine consumed_usd de las vistas informativas.
 * @param courseCohortId cohorte
 * @param studentId alumno
 * @param allocatedUsd crédito vigente
 * @param historicalDebitUsd histórico conciliado
 * @param settledUsd liquidaciones posteriores
 * @param reservedUsd compromisos pendientes
 * @param availableUsd disponible, eventualmente negativo por evidencia tardía
 * @param initializationStatus estado de inicialización
 * @param enforcement modo efectivo
 * @param allocationVersion última asignación
 * @param queriedAt reloj DB */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record EconomicBalanceResponse(@JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("student_id") UUID studentId, @JsonProperty("allocated_usd") String allocatedUsd,
    @JsonProperty("historical_debit_usd") String historicalDebitUsd, @JsonProperty("settled_usd") String settledUsd,
    @JsonProperty("reserved_usd") String reservedUsd, @JsonProperty("available_usd") String availableUsd,
    @JsonProperty("initialization_status") String initializationStatus, String enforcement,
    @JsonProperty("allocation_version") UUID allocationVersion, @JsonProperty("queried_at") Instant queriedAt) {
  /** @param course cohorte
   * @param student alumno
   * @param snapshot saldo consistente
   * @param mode modo efectivo
   * @return DTO decimal */
  public static EconomicBalanceResponse from(UUID course, UUID student, IndividualBudgetPort.Snapshot snapshot, String mode) {
    var balance = snapshot.balance();
    return new EconomicBalanceResponse(course, student, EconomicMoney.format(balance.allocatedUsd()),
        EconomicMoney.format(balance.historicalDebitUsd()), EconomicMoney.format(balance.settledUsd()),
        EconomicMoney.format(balance.reservedUsd()), EconomicMoney.format(balance.availableUsd()),
        snapshot.initialization().status(), mode, snapshot.allocationVersion(), snapshot.queriedAt());
  }
}
