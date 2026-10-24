package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService.CredentialBalance;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Instant;
import java.util.UUID;

// Saldo de una key en "Consumo de IA" y respuesta de cargarle saldo.
/** @param credentialId key
 * @param providerKey protocolo
 * @param displayName nombre visible
 * @param scope {@code GLOBAL}, {@code COURSE} o {@code USER}
 * @param courseCohortId curso de una key de curso, o nulo
 * @param funds saldo de la key, al mismo nivel en el JSON */
public record CredentialFundsItem(
    @JsonProperty("credential_id") UUID credentialId,
    @JsonProperty("provider_key") String providerKey,
    @JsonProperty("display_name") String displayName,
    String scope,
    @JsonProperty("course_cohort_id") @JsonInclude(JsonInclude.Include.ALWAYS) UUID courseCohortId,
    @JsonUnwrapped KeyFundsResponse funds) {

  /** @return el último movimiento, o nulo; se mantiene por compatibilidad */
  @JsonProperty("last_updated_at")
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public Instant lastUpdatedAt() {
    return funds.lastMovement() == null ? null : funds.lastMovement().at();
  }

  /** @param balance saldo de la key
   * @return el ítem en formato de cable */
  public static CredentialFundsItem from(CredentialBalance balance) {
    return new CredentialFundsItem(balance.credentialId(), balance.providerKey(), balance.displayName(),
        balance.key().scope(), balance.key().courseCohortId(), KeyFundsResponse.from(balance));
  }
}
