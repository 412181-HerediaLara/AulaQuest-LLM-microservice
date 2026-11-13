package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CreditEconomyAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ManagedCreditPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayEconomicSettings;
import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Explicit rollout commands for administrators. */
@RestController
@ConditionalOnProperty(name = {"llm.credits.http-enabled", "llm.credits.managed-activation-enabled"}, havingValue = "true")
@RequestMapping("/api/llm/v2/credits/courses/{course}/economy")
public class ManagedCreditController {
  /** Maximum size of public reasons and references. */
  private static final int MAX_TEXT = 200;
  /** Effective administrative budget permission. */
  private static final String ADMIN = "llm.budget-admin.write";
  /** Cohorts excluded from this rollout. */
  private final Set<UUID> excludedCohorts;
  /** Gateway and Courses authorization. */
  private final CreditEconomyAuthorization authorization;
  /** Checkpoint operations. */
  private final CreditProvenancePort provenance;
  /** Cohort transition. */
  private final ManagedCreditPort managed;
  /** Existing inference protection configuration. */
  private final IndividualBudgetSettings settings;
  /** Existing runtime charging and protection switches. */
  private final GatewayEconomicSettings gateway;

  /** @param authorizationParam fresh human authorization
   * @param provenanceParam checkpoint writer
   * @param managedParam transition writer
   * @param settingsParam configured inference protection
   * @param gatewayParam runtime financial protection
   * @param excludedCohortsParam cohorts excluded from rollout */
  public ManagedCreditController(CreditEconomyAuthorization authorizationParam, CreditProvenancePort provenanceParam,
      ManagedCreditPort managedParam, IndividualBudgetSettings settingsParam, GatewayEconomicSettings gatewayParam,
      @Value("${llm.credits.managed-activation.excluded-cohorts}") Set<UUID> excludedCohortsParam) {
    authorization = authorizationParam;
    provenance = provenanceParam;
    managed = managedParam;
    settings = settingsParam;
    gateway = gatewayParam;
    excludedCohorts = Set.copyOf(excludedCohortsParam);
  }

  /** @param course verified cohort
   * @param body checkpoint evidence
   * @return checkpoint reference */
  @RequirePermission(value = ADMIN, legacyRoles = {ADMIN_ROLE}, sensitive = true)
  @PostMapping("/checkpoint")
  public Checkpoint checkpoint(@PathVariable UUID course, @Valid @RequestBody Checkpoint body) {
    var access = authorization.requireAdmin(course, ADMIN);
    provenance.checkpoint(checkpoint(access, body.reference()));
    return body;
  }

  /** @param course verified cohort
   * @return readiness under the current configuration and checkpoint */
  @RequirePermission(value = ADMIN, legacyRoles = {ADMIN_ROLE}, sensitive = true)
  @GetMapping("/activation")
  public Readiness readiness(@PathVariable UUID course) {
    var access = authorization.requireAdmin(course, ADMIN);
    var state = managed.readiness(access.scope());
    return new Readiness(state.mode(), state.version(), state.reconciled(), state.backed(), state.drained(), configured(course));
  }

  /** @param course verified cohort
   * @param key idempotency key
   * @param body transition and readiness evidence
   * @return durable transition command */
  @RequirePermission(value = ADMIN, legacyRoles = {ADMIN_ROLE}, sensitive = true)
  @PostMapping("/activation")
  public CreditFundingController.Result activate(@PathVariable UUID course, @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Activation body) {
    var access = authorization.requireAdmin(course, ADMIN);
    if (!configured(course)) {
      throw new IllegalStateException("Cohort is not eligible for managed rollout");
    }
    var context = new FundingRequestPort.Context(checkpoint(access, body.transition()), access.actor().delegatedUserId(), key);
    return new CreditFundingController.Result(managed.activate(new ManagedCreditPort.Activation(context, body.checkpoint(),
        body.compatibility(), body.reason(), body.version())));
  }

  private boolean configured(UUID course) {
    return !excludedCohorts.contains(course) && settings.enforces(course) && gateway.enabled(ModelFunction.TUTOR) && gateway.protection();
  }

  private static CreditProvenancePort.Checkpoint checkpoint(CreditEconomyAuthorization.Access access, String reference) {
    return new CreditProvenancePort.Checkpoint(access.scope(), reference, access.actor().requestId(), access.actor().traceparent());
  }

  /** @param reference approved checkpoint evidence */
  public record Checkpoint(@NotBlank @Size(max = MAX_TEXT) String reference) { }

  /** @param checkpoint original checkpoint reference
   * @param transition approved transition reference
   * @param compatibility evidence of frontend and writer compatibility
   * @param reason transition reason
   * @param version expected version */
  public record Activation(@NotBlank @Size(max = MAX_TEXT) @JsonProperty("checkpoint_reference") String checkpoint,
      @NotBlank @Size(max = MAX_TEXT) @JsonProperty("transition_reference") String transition,
      @NotBlank @Size(max = MAX_TEXT) @JsonProperty("compatibility_reference") String compatibility,
      @NotBlank @Size(max = MAX_TEXT) String reason, @Positive long version) { }

  /** @param mode cohort economy mode
   * @param version optimistic financial version
   * @param reconciled checkpoint and positions are reconciled
   * @param backed sufficient active backing
   * @param drained no outstanding operations
   * @param configured required economic writers are enabled */
  public record Readiness(String mode, long version, boolean reconciled, boolean backed, boolean drained, boolean configured) { }
}
