package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicMoney;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Instant;
import java.util.UUID;

/** @param id versión histórica
 * @param source origen del crédito
 * @param amounts incremento y total resultante
 * @param actor autor humano o sistema
 * @param reason motivo
 * @param createdAt instante DB */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record BudgetCreditResponse(UUID id, String source, @JsonUnwrapped Amounts amounts,
    @JsonUnwrapped Actor actor, String reason, @JsonProperty("created_at") Instant createdAt) {
  /** @param credit fila append-only
   * @return contrato decimal plano, compatible con OpenAPI */
  public static BudgetCreditResponse from(IndividualBudgetPort.Credit credit) {
    return new BudgetCreditResponse(credit.id(), credit.source(),
        new Amounts(EconomicMoney.format(credit.deltaUsd()), EconomicMoney.format(credit.totalUsd())),
        new Actor(credit.actorId(), credit.actorService()), credit.reason(), credit.createdAt());
  }

  /** @param deltaUsd incremento o diferencia absoluta histórica
   * @param allocatedUsd total resultante */
  public record Amounts(@JsonProperty("delta_usd") String deltaUsd, @JsonProperty("allocated_usd") String allocatedUsd) { }

  /** @param actorId usuario, null para inicialización automática
   * @param actorService servicio, null para una acción humana */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Actor(@JsonProperty("actor_id") UUID actorId, @JsonProperty("actor_service") String actorService) { }
}
