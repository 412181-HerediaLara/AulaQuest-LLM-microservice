package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CreditEconomyAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CreditEconomyAuthorization.Membership;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingAdministrationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingApprovalPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingBackingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CreditFundingService;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.FundsAmount;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Human funding commands; rollout and new Identity capabilities are mandatory. */
@RestController
@ConditionalOnProperty(name = "llm.credits.http-enabled", havingValue = "true")
@RequestMapping("/api/llm/v2/credits/courses/{course}")
public class CreditFundingController {
  /** Durable transport identity header. */
  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
  /** Existing coarse permission, followed by the new mandatory capability. */
  private static final String ADMIN = "llm.budget-admin.write";
  /** Exact USD amount on the HTTP wire. */
  private static final String AMOUNT_USD = "amount_usd";
  /** Authorization and verified context. */
  private final CreditEconomyAuthorization authorization;
  /** Existing atomic financial use cases. */
  private final CreditFundingService service;

  /** @param authorizationParam fresh effective authorization
   * @param serviceParam financial use cases */
  public CreditFundingController(CreditEconomyAuthorization authorizationParam, CreditFundingService serviceParam) {
    authorization = authorizationParam;
    service = serviceParam;
  }

  /** @param course cohort
   * @param key operation identity
   * @param body absolute institutional contribution
   * @return durable command */
  @RequirePermission(value = ADMIN, legacyRoles = {ADMIN_ROLE}, sensitive = true)
  @PostMapping("/funding/admin-contribution")
  public Result contribute(@PathVariable UUID course, @RequestHeader(IDEMPOTENCY_KEY) UUID key,
      @Valid @RequestBody Amount body) {
    var context = context(course, key, body.evidence(), "llm.funding-admin.write", Membership.NONE);
    return new Result(service.contribute(new FundingAdministrationPort.Contribution(context,
        FundsAmount.parse(body.amountUsd()), body.version())));
  }

  /** @param course cohort
   * @param key operation identity
   * @param body owned credential and exact amount
   * @return pending source */
  @RequirePermission(value = "llm.budget.write", sensitive = true,
      legacyRoles = {ADMIN_ROLE, "DOCENTE", "GESTOR", "PROFESSOR", "PROFESSOR_READ_ONLY", TEACHER_ROLE})
  @PostMapping("/funding/requests")
  public Result request(@PathVariable UUID course, @RequestHeader(IDEMPOTENCY_KEY) UUID key,
      @Valid @RequestBody Request body) {
    var context = context(course, key, body.evidence(), "llm.funding.request", Membership.WRITE);
    return new Result(service.request(context, body.credential(), FundsAmount.parse(body.amountUsd())));
  }

  /** @param course cohort
   * @param key operation identity
   * @param body pending source and approved decision
   * @return durable command */
  @RequirePermission(value = ADMIN, legacyRoles = {ADMIN_ROLE}, sensitive = true)
  @PostMapping("/funding/decisions")
  public Result decide(@PathVariable UUID course, @RequestHeader(IDEMPOTENCY_KEY) UUID key,
      @Valid @RequestBody Decision body) {
    var context = context(course, key, body.evidence(), "llm.funding.approve", Membership.NONE);
    return new Result(service.decide(new FundingApprovalPort.Decision(context, body.source(), body.approve(),
        body.sourceVersion(), body.cohortVersion())));
  }

  /** @param course cohort
   * @param key operation identity
   * @param body pending owned source
   * @return cancelled source */
  @RequirePermission(value = "llm.budget.write", sensitive = true,
      legacyRoles = {ADMIN_ROLE, "DOCENTE", "GESTOR", "PROFESSOR", "PROFESSOR_READ_ONLY", TEACHER_ROLE})
  @PostMapping("/funding/cancellations")
  public Result cancel(@PathVariable UUID course, @RequestHeader(IDEMPOTENCY_KEY) UUID key,
      @Valid @RequestBody Cancellation body) {
    var context = context(course, key, body.evidence(), "llm.funding.request", Membership.WRITE);
    return new Result(service.cancel(new FundingRequestPort.Cancellation(context, body.source())));
  }

  /** @param course cohort
   * @param key operation identity
   * @param body explicit cohort or verified economic group limit
   * @return policy identity */
  @RequirePermission(value = ADMIN, legacyRoles = {ADMIN_ROLE}, sensitive = true)
  @PostMapping("/funding/limits")
  public Result limit(@PathVariable UUID course, @RequestHeader(IDEMPOTENCY_KEY) UUID key,
      @Valid @RequestBody Limit body) {
    var context = context(course, key, body.evidence(), "llm.funding-limits.write", Membership.NONE);
    return new Result(service.limit(new FundingRequestPort.LimitChange(context, body.kind(), body.subject(),
        FundsAmount.parse(body.amountUsd()), body.version())));
  }

  /** @param course cohort
   * @param key operation identity
   * @param body restriction or approved reactivation
   * @return durable command */
  @RequirePermission(value = ADMIN, legacyRoles = {ADMIN_ROLE}, sensitive = true)
  @PostMapping("/funding/backing")
  public Result backing(@PathVariable UUID course, @RequestHeader(IDEMPOTENCY_KEY) UUID key,
      @Valid @RequestBody Backing body) {
    var context = context(course, key, body.evidence(), "llm.funding-backing.write", Membership.NONE);
    return new Result(service.changeBacking(new FundingBackingPort.Change(context, body.source(), body.state(),
        body.credential(), body.sourceVersion(), body.cohortVersion())));
  }

  /** @param course cohort
   * @param key operation identity
   * @param body approved replacement amount
   * @return durable command */
  @RequirePermission(value = ADMIN, legacyRoles = {ADMIN_ROLE}, sensitive = true)
  @PostMapping("/funding/substitutions")
  public Result substitute(@PathVariable UUID course, @RequestHeader(IDEMPOTENCY_KEY) UUID key,
      @Valid @RequestBody Substitution body) {
    var context = context(course, key, body.evidence(), "llm.funding-backing.write", Membership.NONE);
    return new Result(service.substitute(new FundingBackingPort.Substitution(context, body.source(),
        FundsAmount.parse(body.amountUsd()), body.sourceVersion(), body.cohortVersion())));
  }

  private FundingRequestPort.Context context(UUID course, UUID key, String evidence, String permission, Membership membership) {
    var access = authorization.require(course, permission, membership);
    var actor = access.actor();
    return new FundingRequestPort.Context(new CreditProvenancePort.Checkpoint(access.scope(), evidence,
        actor.requestId(), actor.traceparent()), actor.delegatedUserId(), key);
  }

  /** @param id durable command, request or policy identity */
  public record Result(UUID id) { }

  /** @param amountUsd exact absolute contribution
   * @param version expected economy version
   * @param evidence approval reference */
  public record Amount(@NotBlank @JsonProperty(AMOUNT_USD) String amountUsd,
      @NotNull @PositiveOrZero Long version, @NotBlank String evidence) { }

  /** @param credential owned key metadata identity
   * @param amountUsd exact request
   * @param evidence request reason */
  public record Request(@NotNull UUID credential, @NotBlank @JsonProperty(AMOUNT_USD) String amountUsd, @NotBlank String evidence) { }

  /** @param source owned pending source
   * @param evidence cancellation reason */
  public record Cancellation(@NotNull UUID source, @NotBlank String evidence) { }

  /** @param source pending source
   * @param approve true for approval
   * @param sourceVersion expected source version
   * @param cohortVersion expected economy version
   * @param evidence economic decision reference */
  public record Decision(@NotNull UUID source, @NotNull Boolean approve,
      @NotNull @PositiveOrZero @JsonProperty("source_version") Long sourceVersion,
      @NotNull @PositiveOrZero @JsonProperty("cohort_version") Long cohortVersion, String evidence) { }

  /** @param kind COHORT or verified BACKING_GROUP
   * @param subject target cohort or verified group
   * @param amountUsd configured ceiling
   * @param version expected policy version
   * @param evidence approved policy reference */
  public record Limit(@NotBlank String kind, @NotNull UUID subject,
      @NotBlank @JsonProperty(AMOUNT_USD) String amountUsd, @NotNull @PositiveOrZero Long version, String evidence) { }

  public record Backing(@NotNull UUID source, @NotBlank String state, UUID credential,
      @NotNull @PositiveOrZero @JsonProperty("source_version") Long sourceVersion,
      @NotNull @PositiveOrZero @JsonProperty("cohort_version") Long cohortVersion, String evidence) { }

  /** @param source restricted source
   * @param amountUsd replacement amount
   * @param sourceVersion expected source version
   * @param cohortVersion expected economy version
   * @param evidence approved replacement reference */
  public record Substitution(@NotNull UUID source, @NotBlank @JsonProperty(AMOUNT_USD) String amountUsd,
      @NotNull @PositiveOrZero @JsonProperty("source_version") Long sourceVersion,
      @NotNull @PositiveOrZero @JsonProperty("cohort_version") Long cohortVersion, String evidence) { }
}
