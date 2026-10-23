package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.AdminGroup;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RequireReadOrWrite;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.ConsumptionFormat;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.ProviderFundsRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Fondos por key global (tarea 10131): cuánto se aportó a cada cuenta de
 * proveedor que paga la plataforma y cuánto se consumió con ella. Convive con
 * el saldo por proveedor. Solo ADMIN. */
@RestController
@RequestMapping("${app.api.private-path}/admin/consumption")
public class AiCredentialFundsController {
  /** Saldo y carga por key. */
  private final AiCredentialFundsService funds;

  /** ADMIN. */
  private final GoldenSetAuthorization authorization;

  /** @param fundsParam saldo y carga por key
   * @param authorizationParam ADMIN */
  public AiCredentialFundsController(AiCredentialFundsService fundsParam, GoldenSetAuthorization authorizationParam) {
    this.funds = fundsParam;
    this.authorization = authorizationParam;
  }

  /** @param includeNonAi si cuenta el consumo de cursos sin IA; por defecto false
   * @return el saldo de cada key global activa */
  @RequireReadOrWrite(AdminGroup.CONSUMPTION)
  @GetMapping("/credentials")
  public CredentialsResponse credentials(@RequestParam(name = "include_non_ai", required = false) String includeNonAi) {
    authorization.requireConsumptionAdmin();
    return new CredentialsResponse(funds.credentials(ConsumptionFilter.parseIncludeNonAi(includeNonAi)).stream()
        .map(CredentialItem::from).toList());
  }

  /** @param credentialId key global
   * @param idempotencyKey UUID que identifica el pedido; obligatorio
   * @param body monto vigente y motivo
   * @return el saldo de la key tras la carga */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission("llm.consumption.write")
  @PutMapping("/credentials/{credential_id}/funds")
  public CredentialItem declare(
      @PathVariable("credential_id") UUID credentialId,
      @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
      @RequestBody ProviderFundsRequest body) {
    var actor = authorization.requireConsumptionAdmin();
    return CredentialItem.from(funds.declare(credentialId, body.amountUsd(), body.reason(), key(idempotencyKey), actor));
  }

  private static UUID key(String text) {
    try {
      return UUID.fromString(text == null ? "" : text.trim());
    } catch (IllegalArgumentException exception) {
      throw new InvalidConsumptionParameterException(
          "Idempotency-Key", "Idempotency-Key es obligatoria y debe ser un UUID", exception);
    }
  }

  /** @param items una por key global */
  public record CredentialsResponse(List<CredentialItem> items) { }

  /** @param fundedUsd total aportado vigente
   * @param consumedUsd consumido con esa key
   * @param remainingUsd lo que queda */
  public record Amounts(
      @JsonProperty("funded_usd") String fundedUsd,
      @JsonProperty("consumed_usd") String consumedUsd,
      @JsonProperty("remaining_usd") String remainingUsd) { }

  /** @param credentialId key global
   * @param providerKey protocolo
   * @param displayName nombre visible
   * @param amounts aportado, consumido y lo que queda (en el JSON, al mismo nivel)
   * @param lastUpdatedAt última carga, o nulo */
  public record CredentialItem(
      @JsonProperty("credential_id") UUID credentialId,
      @JsonProperty("provider_key") String providerKey,
      @JsonProperty("display_name") String displayName,
      @JsonUnwrapped Amounts amounts,
      @JsonProperty("last_updated_at") Instant lastUpdatedAt) {

    static CredentialItem from(AiCredentialFundsService.CredentialBalance balance) {
      return new CredentialItem(balance.credentialId(), balance.providerKey(), balance.displayName(),
          new Amounts(ConsumptionFormat.usd(balance.fundedUsd()), ConsumptionFormat.usd(balance.consumedUsd()),
              ConsumptionFormat.usd(balance.remainingUsd())),
          balance.lastUpdate() == null ? null : balance.lastUpdate().createdAt());
    }
  }
}
