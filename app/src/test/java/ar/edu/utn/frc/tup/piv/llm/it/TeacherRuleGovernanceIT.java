package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherRuleProposalPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherRuleProposalPort.Proposal;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationCandidatesPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.teacherrules.TeacherRuleService;
import ar.edu.utn.frc.tup.piv.llm.application.service.teacherrules.TeacherRuleService.Command;
import ar.edu.utn.frc.tup.piv.llm.application.service.teacherrules.TeacherRuleService.Scope;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Governance and reference scores against PostgreSQL. */
class TeacherRuleGovernanceIT extends AbstractIntegrationIT {
  private static final String RUBRIC = "10000000-0000-0000-0000-000000000002";
  @Autowired private TeacherRuleService service;
  @Autowired private VerificationCandidatesPort candidates;
  @Autowired private CourseEvaluatorRulesPort rules;
  @Autowired private PlatformTransactionManager transactions;
  @MockitoBean private TeacherRuleProposalPort copilot;

  @Test
  void teacherApprovalCreatesAVersionAndCandidateStaysWithinItsOrganization() {
    UUID course = UUID.randomUUID();
    UUID attempt = UUID.randomUUID();
    UUID evaluation = UUID.randomUUID();
    UUID teacher = UUID.randomUUID();
    seedCase(course, attempt, evaluation, teacher);
    var scope = new Scope(TestOrganization.ID, course, teacher);
    when(copilot.propose(any())).thenReturn(new Proposal("Valorar la autonomía", "clarity", List.of()));
    when(copilot.contradictions(any(), any())).thenReturn(List.of());
    var proposed = service.propose(scope, attempt);
    var decided = service.decide(scope, new Command(proposed.id(), "APPROVE", null, List.of()));
    assertThat(decided.version()).isEqualTo(1);
    assertThat(decided.rule().state()).isEqualTo("APPROVED");
    assertThat(candidates.forCourse(TestOrganization.ID, course)).singleElement()
        .satisfies(candidate -> assertThat(candidate.scores()).containsEntry("clarity", 80));
    assertThat(candidates.forCourse(UUID.randomUUID(), course)).isEmpty();
    assertThat(candidates.sanitizedTranscript(TestOrganization.ID, course, attempt))
        .hasValueSatisfying(transcript -> assertThat(transcript.toString()).doesNotContain("alumno@example.com"));
    UUID run = seedRun(course);
    new TransactionTemplate(transactions).executeWithoutResult(
        status -> rules.snapshotForRun(TestOrganization.ID, course, run));
    // La regla entró con la versión que congeló esta corrida; su caso de origen está en el golden set de la corrida.
    UUID golden = jdbc.queryForObject("select golden_set_version_id from llm.calibration_runs where id = ?",
        UUID.class, run);
    UUID originCase = UUID.randomUUID();
    jdbc.update("insert into llm.golden_set_cases (id, golden_set_version_id, case_order, transcript,"
        + " challenge_context, safe_metadata, author, reference_scores) values (?, ?, 0, '[{}]'::jsonb, '{}'::jsonb,"
        + " jsonb_build_object('verification_attempt_id', ?::text), 'verificacion-docente', '{\"clarity\":80}'::jsonb)",
        originCase, golden, attempt);
    assertThat(rules.newRuleIds(run, course)).containsExactly(proposed.id());
    assertThat(rules.newRuleOriginCases(run, course)).containsExactly(originCase);
    assertThat(rules.newRuleIds(run, UUID.randomUUID())).isEmpty();
    assertThat(rules.newRuleOriginCases(run, UUID.randomUUID())).isEmpty();
    service.decide(scope, new Command(proposed.id(), "RETIRE", null, List.of()));
    assertThat(service.version(scope)).isEqualTo(2);
    assertThat(rules.frozenRulesFor(run, course)).singleElement()
        .satisfies(rule -> assertThat(rule.criterion()).isEqualTo("Valorar la autonomía"));
    assertThat(rules.frozenRulesFor(run, UUID.randomUUID())).isEmpty();
  }

  @Test
  void approvingAConflictRetiresTheEarlierRuleInTheSameVersion() {
    UUID course = UUID.randomUUID();
    UUID firstAttempt = UUID.randomUUID();
    UUID secondAttempt = UUID.randomUUID();
    seedCase(course, firstAttempt, UUID.randomUUID(), TEACHER);
    seedCase(course, secondAttempt, UUID.randomUUID(), TEACHER);
    var scope = new Scope(TestOrganization.ID, course, TEACHER);
    when(copilot.propose(any())).thenReturn(new Proposal("Valorar la autonomía", "clarity", List.of()));
    when(copilot.contradictions(any(), any())).thenReturn(List.of());
    var first = service.propose(scope, firstAttempt);
    service.decide(scope, new Command(first.id(), "APPROVE", null, List.of()));
    when(copilot.propose(any())).thenReturn(new Proposal("Valorar el proceso", "clarity", List.of(first.id())));
    when(copilot.contradictions(any(), any())).thenReturn(List.of(first.id()));
    var second = service.propose(scope, secondAttempt);
    var decision = service.decide(scope, new Command(second.id(), "APPROVE", null, List.of(first.id())));
    assertThat(decision.version()).isEqualTo(2);
    assertThat(service.list(scope)).extracting("state").containsExactlyInAnyOrder("RETIRED", "APPROVED");
  }

  @Test
  void endpointsEnforceInputAndCourseScope() throws Exception {
    UUID course = UUID.randomUUID();
    UUID attempt = UUID.randomUUID();
    ownCourse(course);
    seedCase(course, attempt, UUID.randomUUID(), TEACHER);
    when(copilot.propose(any())).thenReturn(new Proposal("Valorar la autonomía", "clarity", List.of()));
    mvc.perform(asHumanTeacher(post("/api/llm/courses/{course}/teacher-rule-proposals", course), course)
        .content("{\"attempt_id\":\"" + attempt + "\"}"))
        .andExpect(status().isCreated());
    mvc.perform(asHumanTeacher(post("/api/llm/courses/{course}/teacher-rule-proposals", course), course)
        .content("{}"))
        .andExpect(status().isBadRequest());
    mvc.perform(asHumanAdminOf(UUID.randomUUID(), get("/api/llm/courses/{course}/teacher-rules", course)))
        .andExpect(status().isNotFound());
  }

  @Test
  void copilotFailureReturnsServerErrorWithoutSavingAProposal() throws Exception {
    UUID course = UUID.randomUUID();
    UUID attempt = UUID.randomUUID();
    ownCourse(course);
    seedCase(course, attempt, UUID.randomUUID(), TEACHER);
    when(copilot.propose(any())).thenThrow(new IllegalStateException("unavailable"));
    mvc.perform(asHumanTeacher(post("/api/llm/courses/{course}/teacher-rule-proposals", course), course)
        .content("{\"attempt_id\":\"" + attempt + "\"}"))
        .andExpect(status().isServiceUnavailable());
    assertThat(service.list(new Scope(TestOrganization.ID, course, TEACHER))).isEmpty();
  }

  @Test
  void snapshotRemainsEmptyWhenFirstRuleIsApprovedLater() {
    UUID course = UUID.randomUUID();
    UUID attempt = UUID.randomUUID();
    seedCase(course, attempt, UUID.randomUUID(), TEACHER);
    UUID run = seedRun(course);
    new TransactionTemplate(transactions).executeWithoutResult(
        status -> rules.snapshotForRun(TestOrganization.ID, course, run));
    var scope = new Scope(TestOrganization.ID, course, TEACHER);
    when(copilot.propose(any())).thenReturn(new Proposal("Valorar la autonomía", "clarity", List.of()));
    when(copilot.contradictions(any(), any())).thenReturn(List.of());
    var proposed = service.propose(scope, attempt);
    service.decide(scope, new Command(proposed.id(), "APPROVE", null, List.of()));
    new TransactionTemplate(transactions).executeWithoutResult(
        status -> rules.snapshotForRun(TestOrganization.ID, course, run));
    assertThat(rules.frozenRulesFor(run, course)).isEmpty();
    assertThat(service.version(scope)).isEqualTo(1);
  }

  @Test
  void missingTranscriptMakesCandidateUnavailable() {
    UUID course = UUID.randomUUID();
    UUID attempt = UUID.randomUUID();
    seedCase(course, attempt, UUID.randomUUID(), TEACHER, false);
    assertThat(candidates.recordResolved(TestOrganization.ID, course, attempt)).isTrue();
    assertThat(candidates.forCourse(TestOrganization.ID, course)).singleElement()
        .satisfies(candidate -> assertThat(candidate.transcriptAvailable()).isFalse());
    assertThat(candidates.sanitizedTranscript(TestOrganization.ID, course, attempt)).isEmpty();
  }

  private UUID seedRun(UUID course) {
    UUID adapter = UUID.randomUUID();
    UUID deployment = UUID.randomUUID();
    UUID family = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    UUID run = UUID.randomUUID();
    jdbc.update("insert into llm.model_adapters (id, provider, created_by_user_id) values (?, ?, ?)",
        adapter, "memory-" + adapter, TEACHER);
    jdbc.update("insert into llm.model_deployments (id, adapter_id, model_id, model_version, provider_key)"
        + " values (?, ?, 'memory', 'v1', 'fake')", deployment, adapter);
    jdbc.update("insert into llm.golden_set_families (id, scope, name, next_version, created_by_user_id,"
        + " organization_id) values (?, 'PLATFORM', ?, 1, ?, ?)", family, "memory-" + family, TEACHER,
        TestOrganization.ID);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id,"
        + " published_at) values (?, ?, 1, 'PUBLISHED', ?, now())", golden, family, TEACHER);
    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id,"
        + " model_deployment_id, state, reason, created_by_user_id, finished_at, organization_id)"
        + " values (?, ?, ?::uuid, ?, ?, 'PASSED', 'MANUAL', ?, now(), ?)",
        run, course, RUBRIC, golden, deployment, TEACHER, TestOrganization.ID);
    return run;
  }

  private void seedCase(UUID course, UUID attempt, UUID evaluation, UUID teacher) {
    seedCase(course, attempt, evaluation, teacher, true);
  }

  private void seedCase(UUID course, UUID attempt, UUID evaluation, UUID teacher, boolean withTranscript) {
    jdbc.update("""
        INSERT INTO llm.published_evaluations (id, attempt_id, course_cohort_id, learner_id,
          rubric_version_id, rubric_kind, provider, model_version_id, prompt_version, policy_version,
          evaluated_content_hash, score, organization_id)
        VALUES (?, ?, ?, ?, ?::uuid, 'MODULAR_CUSTOM', 'fake', 'fake', 'p', 'p', ?, 80, ?)
        """, evaluation, attempt, course, UUID.randomUUID(), RUBRIC, "a".repeat(64), TestOrganization.ID);
    jdbc.update("""
        INSERT INTO llm.published_evaluation_dimensions
          (evaluation_id, dimension_key, label, weight, display_order, score)
        VALUES (?, 'clarity', 'Claridad', 100, 0, 80)
        """, evaluation);
    if (withTranscript) {
      jdbc.update("INSERT INTO llm.published_evaluation_transcripts (evaluation_id, transcript) VALUES (?, ?::jsonb)",
          evaluation, "[{\"role\":\"student\",\"content\":\"Busqué ayuda para entender el error alumno@example.com\"}]");
    }
    jdbc.update("""
        INSERT INTO llm.evaluation_doubts (attempt_id, evaluation_id, organization_id, course_cohort_id,
          state, repetitions, release_due_at, resolved_at, resolved_by)
        VALUES (?, ?, ?, ?, 'CONFIRMED', '[{},{}]'::jsonb, now(), now(), ?)
        """, attempt, evaluation, TestOrganization.ID, course, teacher);
  }
}
