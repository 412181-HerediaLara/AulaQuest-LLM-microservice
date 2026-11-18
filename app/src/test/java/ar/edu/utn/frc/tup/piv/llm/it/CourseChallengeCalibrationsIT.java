package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ChallengeSubcalibrationRepository;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Sección "Desafíos del curso" del panel contra Postgres real: hereda, propia, congelada, curso más
 * nuevo, sesión del copiloto activa y sin permiso. */
class CourseChallengeCalibrationsIT extends AbstractIntegrationIT {
  @Autowired private ObjectMapper json;
  @Autowired private CalibrationRunRepository calibrationRuns;
  @Autowired private ChallengeSubcalibrationRepository subcalibrations;

  private final UUID course = UUID.randomUUID();
  private UUID rubric;
  private UUID golden;
  private UUID deployment;
  private UUID courseRun;

  @BeforeEach
  void seed() {
    ownCourse(course);
    UUID adapter = UUID.randomUUID();
    deployment = UUID.randomUUID();
    rubric = UUID.randomUUID();
    golden = UUID.randomUUID();
    UUID rubricFamily = UUID.randomUUID();
    UUID goldenFamily = UUID.randomUUID();
    jdbc.update("insert into llm.model_adapters (id, provider, created_by_user_id) values (?,?,?)",
        adapter, "panel-" + adapter, TEACHER);
    jdbc.update("insert into llm.model_deployments (id, adapter_id, model_id, model_version, provider_key)"
        + " values (?, ?, 'panel-model', 'v1', 'fake')", deployment, adapter);
    jdbc.update("insert into llm.rubric_families (id, scope, course_id, name, created_by_user_id, organization_id)"
        + " values (?, 'COURSE', ?, ?, ?, 'a0000000-0000-4000-8000-000000000001')",
        rubricFamily, course, "panel-rubric-" + rubricFamily, TEACHER);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, state, created_by_user_id, name,"
        + " published_at) values (?,?,1,'PUBLISHED',?,?,now())", rubric, rubricFamily, TEACHER, "Panel rubric");
    jdbc.update("insert into llm.golden_set_families (id, scope, course_id, name, next_version, created_by_user_id,"
        + " organization_id) values (?, 'COURSE', ?, ?, 2, ?, 'a0000000-0000-4000-8000-000000000001')",
        goldenFamily, course, "panel-golden-" + goldenFamily, TEACHER);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id,"
        + " published_at) values (?,?,1,'PUBLISHED',?,now())", golden, goldenFamily, TEACHER);
    courseRun = run("PASSED");
    jdbc.update("insert into llm.active_calibrations (course_id, calibration_run_id, activated_by_user_id,"
        + " activated_at) values (?,?,?, now() - interval '2 hours')", course, courseRun, TEACHER);
  }

  @Test
  void aChallengeThatInheritsFollowsTheCourseRun() throws Exception {
    UUID challenge = register();

    JsonNode item = item(challenge);

    assertThat(item.path("governing").asText()).isEqualTo("INHERITS");
    assertThat(item.path("calibration_run_id").asText()).isEqualTo(courseRun.toString());
    assertThat(item.path("state").asText()).isEqualTo("PASSED");
    assertThat(item.has("frozen_at")).isFalse();
    assertThat(item.path("course_calibration_newer").asBoolean()).isFalse();
    assertThat(item.path("copilot_session_active").asBoolean()).isFalse();
  }

  @Test
  void aChallengeWithItsOwnCalibrationIsOwnAndTheCourseIsNotNewer() throws Exception {
    UUID challenge = register();
    UUID run = ownRun(challenge);

    JsonNode item = item(challenge);

    assertThat(item.path("governing").asText()).isEqualTo("OWN");
    assertThat(item.path("calibration_run_id").asText()).isEqualTo(run.toString());
    assertThat(item.path("state").asText()).isEqualTo("PASSED");
    assertThat(item.has("frozen_at")).isFalse();
    assertThat(item.path("course_calibration_newer").asBoolean()).isFalse();
  }

  @Test
  void whenTheCourseCalibrationIsActivatedAfterTheOwnOneTheCourseIsNewer() throws Exception {
    UUID challenge = register();
    ownRun(challenge);
    UUID inheriting = register();
    jdbc.update("update llm.active_calibrations set activated_at = now() + interval '1 minute'"
        + " where course_id = ?", course);

    assertThat(item(challenge).path("governing").asText()).isEqualTo("OWN");
    assertThat(item(challenge).path("course_calibration_newer").asBoolean()).isTrue();
    assertThat(item(inheriting).path("course_calibration_newer").asBoolean())
        .as("un desafío que hereda ya sigue al curso: no hay nada que avisar").isFalse();
  }

  @Test
  void aFrozenChallengeKeepsItsRunEvenAfterItExpiresAndSaysSinceWhen() throws Exception {
    UUID challenge = register();
    UUID oldRun = run("EXPIRED");
    jdbc.update("insert into llm.challenge_calibration_assignments (challenge_id, course_id, calibration_run_id,"
        + " first_attempt_id, locked_at, assigned_at) values (?,?,?,?, now() - interval '1 hour',"
        + " now() - interval '3 hours')", challenge, course, oldRun, UUID.randomUUID());

    JsonNode item = item(challenge);

    assertThat(item.path("governing").asText()).isEqualTo("FROZEN");
    assertThat(item.path("calibration_run_id").asText()).isEqualTo(oldRun.toString());
    assertThat(item.path("state").asText()).isEqualTo("EXPIRED");
    assertThat(item.path("frozen_at").asText()).isNotBlank();
    assertThat(item.path("course_calibration_newer").asBoolean())
        .as("el curso activó su calibración después de la del desafío congelado").isTrue();
  }

  @Test
  void aFrozenChallengeOnTheCurrentCourseRunIsNotBehind() throws Exception {
    UUID challenge = register();
    jdbc.update("insert into llm.challenge_calibration_assignments (challenge_id, course_id, calibration_run_id,"
        + " first_attempt_id, locked_at, assigned_at) values (?,?,?,?, now(), now())",
        challenge, course, courseRun, UUID.randomUUID());

    JsonNode item = item(challenge);

    assertThat(item.path("governing").asText()).isEqualTo("FROZEN");
    assertThat(item.path("course_calibration_newer").asBoolean()).isFalse();
  }

  @Test
  void anOwnRunThatExpiredWithoutBeingFrozenFallsBackToTheCourseRun() throws Exception {
    UUID challenge = register();
    UUID run = ownRun(challenge);
    jdbc.update("update llm.calibration_runs set state = 'EXPIRED' where id = ?", run);

    JsonNode item = item(challenge);

    assertThat(item.path("governing").asText()).isEqualTo("INHERITS");
    assertThat(item.path("calibration_run_id").asText()).isEqualTo(courseRun.toString());
  }

  @Test
  void listsRegisteredActiveChallengesAndTheOnesWithACalibrationButNoRegistry() throws Exception {
    UUID registered = register();
    UUID removed = UUID.randomUUID();
    jdbc.update("insert into llm.calibration_required_resources (resource_type, external_resource_id,"
        + " course_cohort_id, source_active, requires_calibration, source_version)"
        + " values ('CHALLENGE',?,?,false,true,1)", removed, course);
    UUID unregistered = UUID.randomUUID();
    ownRunFor(unregistered);

    JsonNode challenges = read().path("challenges");

    java.util.List<String> ids = new java.util.ArrayList<>();
    challenges.forEach(c -> ids.add(c.path("challenge_id").asText()));
    assertThat(ids).containsExactlyInAnyOrder(registered.toString(), unregistered.toString());
    assertThat(ids).doesNotContain(removed.toString());
  }

  @Test
  void aCourseWithoutCalibrationListsItsChallengesWithoutARun() throws Exception {
    jdbc.update("delete from llm.active_calibrations where course_id = ?", course);
    UUID challenge = register();

    JsonNode item = item(challenge);

    assertThat(item.path("governing").asText()).isEqualTo("INHERITS");
    assertThat(item.has("calibration_run_id")).isFalse();
    assertThat(item.has("state")).isFalse();
    assertThat(item.path("course_calibration_newer").asBoolean()).isFalse();
  }

  @Test
  void reportsTheActiveCopilotSessionOfTheCallerOnlyForThatChallenge() throws Exception {
    UUID withSession = register();
    UUID withoutSession = register();
    UUID someoneElses = register();
    session(withSession, TEACHER, "SCOPE");
    session(someoneElses, UUID.randomUUID(), "SCOPE");
    UUID finished = register();
    session(finished, TEACHER, "DONE");

    assertThat(item(withSession).path("copilot_session_active").asBoolean()).isTrue();
    assertThat(item(withoutSession).path("copilot_session_active").asBoolean()).isFalse();
    assertThat(item(someoneElses).path("copilot_session_active").asBoolean()).isFalse();
    assertThat(item(finished).path("copilot_session_active").asBoolean()).isFalse();
  }

  @Test
  void aCallerWhoIsNotTeacherOfTheCourseGets403() throws Exception {
    UUID otherCourse = UUID.randomUUID();
    ownCourse(otherCourse);

    mvc.perform(asHumanTeacher(get("/api/llm/courses/{course}/calibration/challenges", course), otherCourse)
            .header("X-Request-Id", "panel-403"))
        .andExpect(status().isForbidden());
  }

  @Test
  void aRequestWithoutIdentityGets401() throws Exception {
    mvc.perform(get("/api/llm/courses/{course}/calibration/challenges", course)).andExpect(status().isUnauthorized());
  }

  private JsonNode read() throws Exception {
    String body = mvc.perform(asHumanTeacher(get("/api/llm/courses/{course}/calibration/challenges", course), course)
            .header("X-Request-Id", "panel-" + UUID.randomUUID()))
        .andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString();
    return json.readTree(body);
  }

  private JsonNode item(UUID challenge) throws Exception {
    for (JsonNode candidate : read().path("challenges")) {
      if (challenge.toString().equals(candidate.path("challenge_id").asText())) {
        return candidate;
      }
    }
    throw new AssertionError("El desafío " + challenge + " no está en la respuesta");
  }

  private UUID register() {
    UUID challenge = UUID.randomUUID();
    jdbc.update("insert into llm.calibration_required_resources (resource_type, external_resource_id,"
        + " course_cohort_id, source_active, requires_calibration, source_version)"
        + " values ('CHALLENGE',?,?,true,true,1)", challenge, course);
    return challenge;
  }

  /** Corrida propia aprobada que rige al desafío desde hace un rato (después de la del curso). */
  private UUID ownRun(UUID challenge) {
    UUID run = ownRunFor(challenge);
    jdbc.update("update llm.challenge_calibration_assignments set assigned_at = now() - interval '1 hour'"
        + " where challenge_id = ?", challenge);
    return run;
  }

  private UUID ownRunFor(UUID challenge) {
    UUID draft = UUID.randomUUID();
    jdbc.update("insert into llm.calibration_drafts (draft_id, course_id, challenge_id, target_type,"
        + " created_by_user_id) values (?,?,?,'CHALLENGE',?)", draft, course, challenge, TEACHER);
    UUID run = run("PASSED");
    calibrationRuns.registerChallengeRun(run, course, challenge, draft, TEACHER);
    assertThat(subcalibrations.govern(course, challenge, run)).isTrue();
    subcalibrations.activeSlot(course, challenge, run);
    return run;
  }

  private UUID run(String state) {
    UUID run = UUID.randomUUID();
    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id,"
        + " model_deployment_id, state, reason, created_by_user_id, finished_at)"
        + " values (?,?,?,?,?,?::llm.calibration_state,'MANUAL',?,now())",
        run, course, rubric, golden, deployment, state, TEACHER);
    return run;
  }

  private void session(UUID challenge, UUID owner, String stage) {
    jdbc.update("insert into llm.calibration_copilot_sessions (id, organization_id, course_cohort_id,"
        + " challenge_id, owner_user_id, stage, expires_at) values (?,?,?,?,?,?, now() + interval '1 day')",
        UUID.randomUUID(), TestOrganization.ID, course, challenge, owner, stage);
  }
}
