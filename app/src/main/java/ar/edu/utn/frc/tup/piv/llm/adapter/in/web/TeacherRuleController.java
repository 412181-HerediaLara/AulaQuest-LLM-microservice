package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.FrozenRule;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherRuleStore.Rule;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationCandidatesPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseEvaluationStatusService;
import ar.edu.utn.frc.tup.piv.llm.application.service.teacherrules.TeacherRuleService;
import ar.edu.utn.frc.tup.piv.llm.application.service.teacherrules.TeacherRuleService.Command;
import ar.edu.utn.frc.tup.piv.llm.application.service.teacherrules.TeacherRuleService.Scope;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Course-scoped teacher rules and resolved verification cases. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}")
public class TeacherRuleController {
  /** Maximum number of cases in a calibration. */
  private static final int MAX_CASES = 12;
  /** Rule workflow. */
  private final TeacherRuleService service;
  /** Case references. */
  private final VerificationCandidatesPort candidateStore;
  /** Human identity. */
  private final GoldenSetAuthorization identity;
  /** Course permission and ownership gate. */
  private final CourseAuthorization courses;
  /** Governing calibration status. */
  private final CourseEvaluationStatusService status;
  /** Organization scope bound by the gateway and course gate. */
  private final OrganizationScopeContext organizations;

  /** @param serviceParam rule workflow
   * @param candidatesParam case references
   * @param identityParam human identity
   * @param coursesParam course gate
   * @param organizationsParam organization scope
   * @param statusParam governing calibration status */
  public TeacherRuleController(TeacherRuleService serviceParam, VerificationCandidatesPort candidatesParam,
      GoldenSetAuthorization identityParam, CourseAuthorization coursesParam,
      OrganizationScopeContext organizationsParam, CourseEvaluationStatusService statusParam) {
    service = serviceParam;
    candidateStore = candidatesParam;
    identity = identityParam;
    courses = coursesParam;
    organizations = organizationsParam;
    status = statusParam;
  }

  /** @param courseId course to read
   * @return rules and current budget */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "llm.calibration.read",
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/teacher-rules")
  public RuleList list(@PathVariable UUID courseId) {
    Scope scope = scope(courseId, false);
    List<Rule> items = service.list(scope);
    Set<UUID> withoutEffect = status.rulesWithoutEffectOnNewCases(courseId);
    return new RuleList(items.stream().map(rule -> view(rule, withoutEffect.contains(rule.id()))).toList(),
        items.stream().filter(rule -> "APPROVED".equals(rule.state())).count(), service.limit(), service.version(scope));
  }

  /** @param courseId course owning the case
   * @param body resolved attempt
   * @return newly proposed rule */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/teacher-rule-proposals")
  public ResponseEntity<RuleView> propose(@PathVariable UUID courseId, @Valid @RequestBody ProposalRequest body) {
    return ResponseEntity.status(HttpStatus.CREATED).body(view(service.propose(scope(courseId, true), body.attemptId())));
  }

  /** @param courseId owning course
   * @param ruleId rule identifier
   * @param body teacher decision
   * @return updated rule and version */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/teacher-rules/{ruleId}/decision")
  public DecisionView decide(@PathVariable UUID courseId, @PathVariable UUID ruleId,
      @Valid @RequestBody DecisionRequest body) {
    Scope scope = scope(courseId, true);
    var decision = service.decide(scope, new Command(ruleId, body.action(), body.criterion(),
        body.retireRuleIds() == null ? List.of() : body.retireRuleIds()));
    boolean outdated = decision.changed() && status.activeCalibration(courseId).map(status::skillsOutdated).orElse(false);
    return new DecisionView(view(decision.rule()), decision.version(), outdated);
  }

  /** @param courseId owning course
   * @return resolved candidates and missing-source count */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "llm.calibration.read",
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/verification-candidates")
  public CandidateList candidates(@PathVariable UUID courseId) {
    Scope scope = scope(courseId, false);
    var all = candidateStore.forCourse(scope.organization(), scope.course());
    long available = all.stream().filter(VerificationCandidatesPort.Candidate::transcriptAvailable).count();
    return new CandidateList(all.stream().map(candidate -> new CandidateView(candidate.attemptId(),
        candidate.transcriptAvailable() ? "CANDIDATE" : "INVALID", candidate.resolvedAt().toString())).toList(),
        all.size() - available, Math.max(0, available - MAX_CASES));
  }

  private Scope scope(UUID course, boolean write) {
    var actor = write
        ? courses.requireCourseEditor(course, identity::requirePermittedUser)
        : courses.requireCourseManager(course, identity::requirePermittedUser);
    UUID organization = organizations.organizationId().orElseThrow(OrganizationScopeUnavailableException::new);
    return new Scope(organization, course, actor.delegatedUserId());
  }

  private static RuleView view(Rule rule) {
    return view(rule, false);
  }

  private static RuleView view(Rule rule, boolean withoutEffect) {
    return new RuleView(rule.id(), rule.attemptId(), rule.criterion(), rule.dimension(), rule.state(),
        "SYSTEM", rule.approvedBy(), rule.enteredVersion(), rule.conflicts(), withoutEffect);
  }

  public record ProposalRequest(@JsonProperty("attempt_id") @NotNull UUID attemptId) { }
  public record DecisionRequest(@NotNull String action, String criterion,
      @JsonProperty("retire_rule_ids") List<UUID> retireRuleIds) { }
  public record RuleView(UUID id, @JsonProperty("origin_attempt_id") UUID originAttemptId,
      String criterion, String dimension, String state, @JsonProperty("proposed_by") String proposedBy,
      @JsonProperty("approved_by") UUID approvedBy, @JsonProperty("entered_version") Long enteredVersion,
      List<FrozenRule> conflicts,
      @JsonProperty("without_effect_on_new_cases")
      @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT)
      boolean withoutEffectOnNewCases) { }
  public record RuleList(List<RuleView> items, @JsonProperty("active_count") long activeCount,
      @JsonProperty("active_limit") int activeLimit, long version) { }
  public record DecisionView(RuleView rule, long version,
      @JsonProperty("recalibration_required") boolean recalibrationRequired) { }
  public record CandidateView(@JsonProperty("attempt_id") UUID attemptId, String state,
      @JsonProperty("resolved_at") String resolvedAt) { }
  public record CandidateList(List<CandidateView> items, @JsonProperty("missing_transcripts") long missingTranscripts,
      long overflow) { }
}
