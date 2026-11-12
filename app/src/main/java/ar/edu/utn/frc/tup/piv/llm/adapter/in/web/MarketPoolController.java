package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CreditEconomyAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CreditEconomyAuthorization.Membership;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands.PoolView;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketPoolProvisioningService;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market.WholeCreditsDeserializer;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Teacher command that provisions the pool of one Mercado AI credits offer
 * (B8, PROPUESTO). It exists only with {@code llm.credits.market.enabled=true}
 * and requires the course's AI budget permission plus an active teacher
 * membership, like a funding request. */
@RestController
@ConditionalOnProperty(name = "llm.credits.market.enabled", havingValue = "true")
@RequestMapping("/api/llm/v2/credits/courses/{course}/market/pools")
public class MarketPoolController {
  /** Course AI budget permission, already granted to teachers. */
  private static final String BUDGET_WRITE = "llm.budget.write";
  /** Authorization and verified context. */
  private final CreditEconomyAuthorization authorization;
  /** Pool provisioning use case. */
  private final MarketPoolProvisioningService service;

  /** @param authorizationParam fresh effective authorization
   * @param serviceParam pool provisioning use case */
  public MarketPoolController(CreditEconomyAuthorization authorizationParam, MarketPoolProvisioningService serviceParam) {
    authorization = authorizationParam;
    service = serviceParam;
  }

  /** @param course cohort that owns the offer
   * @param key operation identity; a retry with the same key replays
   * @param body offer, package and number of packages
   * @return the pool Mercado will link the offer to */
  @RequirePermission(value = BUDGET_WRITE, sensitive = true,
      legacyRoles = {ADMIN_ROLE, "DOCENTE", "GESTOR", "PROFESSOR", TEACHER_ROLE})
  @PostMapping
  public MarketPool provision(@PathVariable UUID course, @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody MarketPoolProvision body) {
    var access = authorization.require(course, BUDGET_WRITE, Membership.WRITE);
    var actor = access.actor();
    String evidence = body.evidence() == null || body.evidence().isBlank()
        ? "market-offer:" + body.offerId() : body.evidence();
    var context = new FundingRequestPort.Context(new CreditProvenancePort.Checkpoint(access.scope(), evidence,
        actor.requestId(), actor.traceparent()), actor.delegatedUserId(), key);
    return MarketPool.of(body.offerId(), service.provision(context, body.offerId(), body.packageCredits(), body.packages()));
  }

  /** @param offerId Mercado offer id, canonical decimal
   * @param packageCredits credits of one package, as the offer sells it
   * @param packages packages the pool can sell
   * @param evidence optional reason; defaults to the offer reference */
  public record MarketPoolProvision(@NotBlank @JsonProperty("offer_id") String offerId,
      @NotNull @Positive @JsonProperty("package_credits") @JsonDeserialize(using = WholeCreditsDeserializer.class) Long packageCredits,
      @NotNull @Positive @JsonDeserialize(using = WholeCreditsDeserializer.class) Long packages, String evidence) { }

  /** @param capacityPoolId pool Mercado links the offer to
   * @param offerId Mercado offer id
   * @param state OPEN, CLOSING or CLOSED
   * @param packageCredits credits of one package
   * @param packagesAvailable whole packages the pool can still reserve */
  public record MarketPool(@JsonProperty("capacity_pool_id") UUID capacityPoolId, @JsonProperty("offer_id") String offerId,
      String state, @JsonProperty("package_credits") long packageCredits,
      @JsonProperty("packages_available") long packagesAvailable) {

    static MarketPool of(String offerId, PoolView view) {
      return new MarketPool(view.pool(), offerId, view.state(), view.packageCredits(), view.packagesAvailable());
    }
  }
}
