package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicMoney;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.UUID;

/** Versión histórica de crédito, no débito físico.
 * @param id versión
 * @param source origen
 * @param deltaUsd incremento o diferencia absoluta
 * @param allocatedUsd total resultante
 * @param actorId usuario autorizado, null para sistema
 * @param actorService servicio de inicialización
 * @param reason motivo
 * @param createdAt reloj DB */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record BudgetCreditResponse(UUID id, String source, @JsonProperty("delta_usd") String deltaUsd,
    @JsonProperty("allocated_usd") String allocatedUsd, @JsonProperty("actor_id") UUID actorId,
    @JsonProperty("actor_service") String actorService, String reason, @JsonProperty("created_at") Instant createdAt) {
  /** @param credit fila append-only
   * @return contrato decimal */
  public static BudgetCreditResponse from(IndividualBudgetPort.Credit credit) {
    return new BudgetCreditResponse(credit.id(), credit.source(), EconomicMoney.format(credit.deltaUsd()),
        EconomicMoney.format(credit.totalUsd()), credit.actorId(), credit.actorService(), credit.reason(), credit.createdAt());
  }
}
