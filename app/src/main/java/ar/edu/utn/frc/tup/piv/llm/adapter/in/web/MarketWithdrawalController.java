package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CreditEconomyAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort.Checkpoint;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort.Context;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketCreditChannelService;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Institutional withdrawal of delivered rights, with money handled separately by Mercado. */
@RestController
@ConditionalOnProperty(name = {"llm.credits.market.enabled", "llm.credits.market.finality-enabled"}, havingValue = "true")
@RequestMapping("/api/llm/v2/credits/courses/{course}/market/orders")
public class MarketWithdrawalController {
  /** Maximum size of public reasons and references. */
  private static final int MAX_TEXT = 200;
  /** Effective administrative capability. */
  private static final String ADMIN = "llm.budget-admin.write";
  /** Verified institutional authorization. */
  private final CreditEconomyAuthorization authorization;
  /** B8 order command. */
  private final MarketCreditChannelService market;

  /** @param authorizationParam verified institutional authorization
   * @param marketParam B8 order service */
  public MarketWithdrawalController(CreditEconomyAuthorization authorizationParam, MarketCreditChannelService marketParam) {
    authorization = authorizationParam;
    market = marketParam;
  }

  /** @param course cohort
   * @param order Mercado order reference
   * @param key durable approval operation
   * @param body payment and decision references
   * @return immutable withdrawal proof */
  @RequirePermission(value = ADMIN, legacyRoles = {ADMIN_ROLE}, sensitive = true)
  @PostMapping("/{order}/withdrawal")
  public Proof withdraw(@PathVariable UUID course, @PathVariable UUID order,
      @RequestHeader("Idempotency-Key") UUID key, @Valid @RequestBody Withdrawal body) {
    var access = authorization.requireAdmin(course, ADMIN);
    var actor = access.actor();
    var context = new Context(new Checkpoint(access.scope(), body.evidence(), actor.requestId(), actor.traceparent()),
        actor.delegatedUserId(), key);
    var result = market.withdraw(context, order.toString(), body.hold().toString(), body.reason());
    return new Proof(order, result.proof(), result.kind(), result.at());
  }

  /** @param hold verified at the monetary authority
   * @param evidence approved decision reference
   * @param reason institutional cause */
  public record Withdrawal(@NotNull @JsonProperty("hold_id") UUID hold, @NotBlank @Size(max = MAX_TEXT) String evidence,
      @NotBlank @Size(max = MAX_TEXT) String reason) { }

  /** @param order stable commercial reference
   * @param proof immutable disposition identifier
   * @param state outcome
   * @param at decision time */
  public record Proof(@JsonProperty("order_id") UUID order, @JsonProperty("proof_id") UUID proof, String state,
      @JsonProperty("decided_at") Instant at) { }
}
