package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.SkillIncidentReprocessingException;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.ReprocessSkillIncidentUseCase.ReprocessSkillIncidentCommand;
import ar.edu.utn.frc.tup.piv.llm.application.service.SkillIncidentReprocessingService;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.SkillIncidentReprocessingController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.SkillIncidentReprocessRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.DeferredAttempt;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** IT de D-132 contra PostgreSQL real (V58): la subcorrida durable se registra,
 * conserva el snapshot inmutable de la evaluación previa, reencola el intento sin
 * pisar el histórico, es idempotente por clave y nunca invoca una versión de
 * skill deshabilitada. */
class SkillIncidentReprocessingIT extends AbstractIntegrationIT {

  private static final String HASH = "b".repeat(64);

  @Autowired SkillIncidentReprocessingService service;
  @Autowired SkillIncidentReprocessingController controller;
  @Autowired DeferredEvaluationRepository deferred;

  private final List<UUID> attempts = new ArrayList<>();
  private final List<UUID> incidents = new ArrayList<>();
  private final List<UUID> snapshots = new ArrayList<>();

  @AfterEach
  void cleanUp() {
    SecurityContextHolder.clearContext();
    RequestContextHolder.resetRequestAttributes();
    for (UUID attempt : attempts) {
      jdbc.update(
          "delete from llm.skill_incident_reprocessing_runs where target_attempt_id = ?", attempt);
      jdbc.update("delete from llm.deferred_evaluation_resumptions where attempt_id = ?", attempt);
      jdbc.update("delete from llm.deferred_evaluation_failures where attempt_id = ?", attempt);
      jdbc.update("delete from llm.deferred_evaluations where attempt_id = ?", attempt);
    }
    for (UUID snapshot : snapshots) {
      jdbc.update("delete from llm.evaluation_profile_snapshots where id = ?", snapshot);
    }
    for (UUID incident : incidents) {
      jdbc.update("delete from llm.evaluator_incidents where id = ?", incident);
    }
    jdbc.update("""
        delete from llm.evaluator_skill_versions v
         using llm.evaluator_skill_artifacts ar
         where v.artifact_id = ar.artifact_id and ar.skill_key like 'it-reproc-%'
        """);
    jdbc.update("delete from llm.evaluator_skill_artifacts where skill_key like 'it-reproc-%'");
    jdbc.update("delete from llm.evaluator_skills where skill_key like 'it-reproc-%'");
  }

  @Test
  void v58MigrationAddsOriginIncidentFkAndReprocessingTable() {
    assertThat(jdbc.queryForObject(
            "select count(*) from information_schema.columns where table_schema = 'llm'"
                + " and table_name = 'deferred_evaluations' and column_name = 'origin_incident_id'",
            Integer.class))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject(
            "select count(*) from information_schema.tables where table_schema = 'llm'"
                + " and table_name = 'skill_incident_reprocessing_runs'",
            Integer.class))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject(
            "select count(*) from pg_indexes where schemaname = 'llm' and indexname in"
                + " ('skill_incident_reprocessing_runs_course_idx',"
                + " 'skill_incident_reprocessing_runs_incident_idx')",
            Integer.class))
        .isEqualTo(2);
    assertThat(jdbc.queryForObject(
            "select delete_rule from information_schema.referential_constraints"
                + " where constraint_name = 'deferred_evaluations_origin_incident_fk'",
            String.class))
        .isEqualTo("RESTRICT");
  }

  @Test
  void deferredAttemptWithTranscriptKeepsLocalReenqueueBehavior() {
    UUID course = UUID.randomUUID();
    UUID origin = newSkillVersion("DISABLED");
    UUID target = newSkillVersion("AVAILABLE");
    UUID snapshot = newSnapshot(course);
    UUID incident = newIncident("RESOLVED");
    UUID attempt = newAttemptWithTranscript(course, snapshot);

    assertThat(service.reprocess(command(incident, origin, target, attempt)).status().name())
        .isEqualTo("COMPLETED");
    assertThat(jdbc.queryForObject(
            "select state from llm.deferred_evaluations where attempt_id = ?", String.class, attempt))
        .isEqualTo("QUEUED");
    assertThat(jdbc.queryForObject(
            "select transcript::text from llm.deferred_evaluations where attempt_id = ?",
            String.class,
            attempt))
        .contains("origin transcript");
    assertThat(jdbc.queryForObject(
            "select count(*) from llm.deferred_evaluation_resumptions where attempt_id = ?",
            Integer.class,
            attempt))
        .isEqualTo(1);
  }

  @Test
  void exhaustedAttemptCannotBeReprocessedWithoutOriginTranscript() {
    UUID course = UUID.randomUUID();
    UUID origin = newSkillVersion("DISABLED");
    UUID target = newSkillVersion("AVAILABLE");
    UUID snapshot = newSnapshot(course);
    UUID incident = newIncident("RESOLVED");
    UUID attempt = newAttempt(course, snapshot);

    UUID admin = UUID.randomUUID();
    var auth = UsernamePasswordAuthenticationToken.authenticated(
        admin.toString(), null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    auth.setDetails(new GatewayCallerDetails(admin.toString(), "req-http", "trace-http", java.util.Set.of("ADMIN")));
    SecurityContextHolder.getContext().setAuthentication(auth);
    // The controller is proxied by the authz starter: the legacy role it reads
    // comes from the gateway headers of the current request.
    var request = new MockHttpServletRequest();
    request.addHeader("X-User-Id", admin.toString());
    request.addHeader("X-Principal-Type", "user");
    request.addHeader("X-User-Roles", "ADMIN");
    request.addHeader("X-Request-Id", "req-http");
    request.addHeader("X-Organization-Id", UUID.randomUUID().toString());
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    var result = controller.reprocess(
        incident,
        "it-reprocess-" + UUID.randomUUID(),
        "req-http",
        "00-0123456789abcdef0123456789abcdef-0123456789abcdef-01",
        new SkillIncidentReprocessRequest(origin, target, attempt, "revisión administrativa"));

    assertThat(result.status().name()).isEqualTo("AWAITING_ORIGIN_RESEND");
    var run = jdbc.queryForMap(
        "select status, origin_incident_id, target_skill_version_id, profile_snapshot_id,"
            + " snapshot_content::text as snapshot_content, completed_at"
            + " from llm.skill_incident_reprocessing_runs where target_attempt_id = ?",
        attempt);
    assertThat(run.get("status")).isEqualTo("AWAITING_ORIGIN_RESEND");
    assertThat(run.get("origin_incident_id")).isEqualTo(incident);
    assertThat(run.get("target_skill_version_id")).isEqualTo(target);
    assertThat(run.get("profile_snapshot_id")).isEqualTo(snapshot);
    assertThat(run.get("snapshot_content").toString()).contains("rubricVersionId");
    assertThat(run.get("completed_at")).isNull();

    var deferred = jdbc.queryForMap(
        "select state, resume_epoch, origin_incident_id, evaluation_profile_snapshot_id"
            + " from llm.deferred_evaluations where attempt_id = ?",
        attempt);
    assertThat(deferred.get("state")).isEqualTo("RETRY_EXHAUSTED");
    assertThat(deferred.get("resume_epoch")).isEqualTo(0);
    assertThat(deferred.get("origin_incident_id")).isNull();
    assertThat(deferred.get("evaluation_profile_snapshot_id")).isEqualTo(snapshot);
    assertThat(jdbc.queryForObject(
            "select count(*) from llm.deferred_evaluation_resumptions where attempt_id = ?",
            Integer.class,
            attempt))
        .isZero();

    this.deferred.enqueue(
        new DeferredAttempt(
            attempt, course, UUID.randomUUID(), null, json.createArrayNode().add("resend"), null),
        "ORIGIN_RESEND",
        Instant.now());

    assertThat(jdbc.queryForObject(
            "select state from llm.deferred_evaluations where attempt_id = ?", String.class, attempt))
        .isEqualTo("DEFERRED");
    assertThat(jdbc.queryForObject(
            "select status from llm.skill_incident_reprocessing_runs where target_attempt_id = ?",
            String.class,
            attempt))
        .isEqualTo("PENDING");
    assertThat(jdbc.queryForObject(
            "select count(*) from llm.deferred_evaluation_resumptions"
                + " where attempt_id = ? and reason = 'SKILL_INCIDENT_ORIGIN_RESEND'",
            Integer.class,
            attempt))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject(
            "select resume_epoch from llm.deferred_evaluations where attempt_id = ?",
            Integer.class,
            attempt))
        .isEqualTo(1);
  }

  @Test
  void exhaustedReprocessingWaitsForTheOriginResendWithoutDuplicatingSubRun() {
    UUID course = UUID.randomUUID();
    UUID origin = newSkillVersion("DISABLED");
    UUID target = newSkillVersion("AVAILABLE");
    UUID snapshot = newSnapshot(course);
    UUID incident = newIncident("RESOLVED");
    UUID attempt = newAttempt(course, snapshot);
    ReprocessSkillIncidentCommand command = command(incident, origin, target, attempt);

    assertThat(service.reprocess(command).status().name()).isEqualTo("AWAITING_ORIGIN_RESEND");
    assertThat(service.reprocess(command).status().name()).isEqualTo("AWAITING_ORIGIN_RESEND");
    assertThat(jdbc.queryForObject(
            "select count(*) from llm.skill_incident_reprocessing_runs"
                + " where origin_incident_id = ?",
            Integer.class,
            incident))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject(
            "select status from llm.skill_incident_reprocessing_runs where target_attempt_id = ?",
            String.class,
            attempt))
        .isEqualTo("AWAITING_ORIGIN_RESEND");
  }

  @Test
  void neverReprocessesWhenTheTargetVersionIsDisabled() {
    UUID course = UUID.randomUUID();
    UUID origin = newSkillVersion("AVAILABLE");
    UUID target = newSkillVersion("DISABLED");
    UUID snapshot = newSnapshot(course);
    UUID incident = newIncident("RESOLVED");
    UUID attempt = newAttempt(course, snapshot);

    assertThatThrownBy(() -> service.reprocess(command(incident, origin, target, attempt)))
        .isInstanceOfSatisfying(
            SkillIncidentReprocessingException.class,
            exception ->
                assertThat(exception.code())
                    .isEqualTo(SkillIncidentReprocessingService.SKILL_VERSION_NOT_INVOCABLE));

    assertThat(jdbc.queryForObject(
            "select count(*) from llm.skill_incident_reprocessing_runs where target_attempt_id = ?",
            Integer.class,
            attempt))
        .isZero();
    assertThat(jdbc.queryForObject(
            "select state from llm.deferred_evaluations where attempt_id = ?", String.class, attempt))
        .isEqualTo("RETRY_EXHAUSTED");
  }

  @Test
  void unresolvedIncidentIsNotReprocessable() {
    UUID course = UUID.randomUUID();
    UUID origin = newSkillVersion("AVAILABLE");
    UUID snapshot = newSnapshot(course);
    UUID incident = newIncident("OPEN");
    UUID attempt = newAttempt(course, snapshot);

    assertThatThrownBy(() -> service.reprocess(command(incident, origin, origin, attempt)))
        .isInstanceOfSatisfying(
            SkillIncidentReprocessingException.class,
            exception ->
                assertThat(exception.code())
                    .isEqualTo(SkillIncidentReprocessingService.INCIDENT_NOT_REPROCESSABLE));

    assertThat(jdbc.queryForObject(
            "select count(*) from llm.skill_incident_reprocessing_runs where target_attempt_id = ?",
            Integer.class,
            attempt))
        .isZero();
  }

  private static ReprocessSkillIncidentCommand command(
      UUID incident, UUID origin, UUID target, UUID attempt) {
    return new ReprocessSkillIncidentCommand(
        incident, origin, target, attempt, "Reproceso D-132", null, "req-it", "trace-it");
  }

  private UUID newIncident(String status) {
    UUID id = UUID.randomUUID();
    int inserted = jdbc.update(
        "insert into llm.evaluator_incidents (organization_id, id, status, reason_code, opened_at, resolved_at)"
            + " values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, ?, 'SKILL_INCIDENT', now(), case when ? = 'RESOLVED' then now() end)"
            + " on conflict do nothing",
        id,
        status,
        status);
    if (inserted > 0) {
      incidents.add(id);
      return id;
    }

    // V99 enforces one open incident globally. Reuse the fixture that already owns that slot,
    // including when another integration test inserts it concurrently.
    return jdbc.queryForObject(
        "select id from llm.evaluator_incidents where status = 'OPEN' order by opened_at limit 1",
        UUID.class);
  }

  private UUID newSnapshot(UUID course) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "insert into llm.evaluation_profile_snapshots"
            + " (id, course_id, profile_hash, profile_version, profile_content)"
            + " values (?, ?, ?, 'rubric-1', '{\"rubricVersionId\":\"r\"}'::jsonb)",
        id,
        course,
        HASH);
    snapshots.add(id);
    return id;
  }

  private UUID newAttempt(UUID course, UUID snapshot) {
    UUID attempt = UUID.randomUUID();
    jdbc.update(
        "insert into llm.deferred_evaluations"
            + " (attempt_id, course_cohort_id, learner_id, transcript, state,"
            + " evaluation_profile_snapshot_id, last_reason, retry_count, organization_id)"
            + " values (?, ?, ?, null, 'RETRY_EXHAUSTED', ?, 'MODEL_UNAVAILABLE', 5,"
            + " 'a0000000-0000-4000-8000-000000000001'::uuid)",
        attempt,
        course,
        UUID.randomUUID(),
        snapshot);
    attempts.add(attempt);
    return attempt;
  }

  private UUID newAttemptWithTranscript(UUID course, UUID snapshot) {
    UUID attempt = UUID.randomUUID();
    jdbc.update(
        "insert into llm.deferred_evaluations"
            + " (attempt_id, course_cohort_id, learner_id, transcript, state,"
            + " evaluation_profile_snapshot_id, last_reason, retry_count, organization_id)"
            + " values (?, ?, ?, '[\"origin transcript\"]'::jsonb, 'DEFERRED', ?,"
            + " 'MODEL_UNAVAILABLE', 2, 'a0000000-0000-4000-8000-000000000001'::uuid)",
        attempt,
        course,
        UUID.randomUUID(),
        snapshot);
    attempts.add(attempt);
    return attempt;
  }

  private UUID newSkillVersion(String state) {
    String skillKey = "it-reproc-" + UUID.randomUUID().toString().replace("-", "").substring(0, 18);
    jdbc.update(
        "insert into llm.evaluator_skills"
            + " (skill_key,name,description,tool_type,system_instruction,enabled_by_default)"
            + " values (?,?,?,?,?,false)",
        skillKey,
        "IT reproc",
        "IT reproc",
        "STATIC_ANALYSIS",
        "# it");
    UUID artifact = UUID.randomUUID();
    jdbc.update(
        "insert into llm.evaluator_skill_artifacts (artifact_id,skill_key,artifact_type)"
            + " values (?,?,'MARKDOWN')",
        artifact,
        skillKey);
    UUID version = UUID.randomUUID();
    jdbc.update(
        "insert into llm.evaluator_skill_versions"
            + " (skill_version_id,artifact_id,version_number,content_markdown,content_hash,state,"
            + " created_by_user_id)"
            + " values (?,?,1,?,?,?,?)",
        version,
        artifact,
        "# it " + skillKey,
        HASH,
        state,
        UUID.randomUUID());
    return version;
  }
}
