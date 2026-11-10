package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationMetricsRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationHierarchyRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.ChallengeOverlay;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDimensionOverride;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationSkillOverlay;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CourseBaseline;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationMetric;
import java.math.BigDecimal;
import java.util.UUID;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

class CalibrationMetricsRepositoryIT extends AbstractIntegrationIT {
  @Autowired CalibrationMetricsRepository metrics;
  @Autowired CalibrationHierarchyRepository hierarchy;
  @Autowired ar.edu.utn.frc.tup.piv.llm.application.parameter.Par14Thresholds par14;

  @Test
  void recordsAndReadsMetricsFromTheV51Table() {
    Fixture fixture = new Fixture();
    CalibrationMetric metric =
        new CalibrationMetric(
            fixture.runId,
            fixture.caseId,
            fixture.subcriterionId,
            new BigDecimal("80.0000"),
            new BigDecimal("75.0000"),
            new BigDecimal("5.0000"),
            new BigDecimal("10.0000"));

    metrics.record(metric);
    metrics.record(metric);

    assertThat(metrics.findByRun(fixture.runId)).containsExactly(metric);
    assertThat(metrics.belongsToCourse(fixture.courseId, fixture.runId)).isTrue();
    assertThat(metrics.belongsToCourse(UUID.randomUUID(), fixture.runId)).isFalse();
  }

  @Test
  void metricsHttpRouteAllowsOwnRunAndHidesAnotherCoursesRun() throws Exception {
    Fixture fixture = new Fixture();
    UUID otherCourse = UUID.randomUUID();

    mvc.perform(asHumanTeacher(get("/api/llm/courses/{course}/calibrations/{run}/metrics",
            fixture.courseId, fixture.runId), fixture.courseId)
            .header("X-Request-Id", "metrics-own")
            .header("traceparent", "00-00000000000000000000000000000001-0000000000000001-01"))
        .andExpect(status().isOk());
    mvc.perform(asHumanTeacher(get("/api/llm/courses/{course}/calibrations/{run}/metrics",
            otherCourse, fixture.runId), otherCourse)
            .header("X-Request-Id", "metrics-foreign")
            .header("traceparent", "00-00000000000000000000000000000002-0000000000000002-01"))
        .andExpect(status().isNotFound());
  }

  @Test
  void persistsAndReadsBaselineAndOverlayByCourseScopedKeys() throws Exception {
    Fixture fixture = new Fixture();
    CourseBaseline baseline = new CourseBaseline(UUID.randomUUID(), fixture.courseId, fixture.runId,
        fixture.rubricId, fixture.goldenId, "profile");
    CallerIdentity baselineActor =
        new CallerIdentity("it", UUID.randomUUID(), "req-baseline", "trace");
    CourseBaseline savedBaseline = hierarchy.saveBaseline(baseline, baselineActor);
    assertThat(savedBaseline.profileHash()).hasSize(64).isNotEqualTo(baseline.profileHash());
    assertThat(hierarchy.findBaseline(fixture.courseId, fixture.runId)).contains(savedBaseline);
    assertThat(jdbc.queryForObject("select created_by_user_id from "
        + "llm.calibration_course_baselines where baseline_id=?", UUID.class, baseline.id()))
        .isEqualTo(baselineActor.delegatedUserId());
    String snapshot = jdbc.queryForObject("select snapshot::text from llm.calibration_course_baselines "
        + "where baseline_id=?", String.class, baseline.id());
    assertThat(snapshot).doesNotContain("{}")
        .contains(fixture.courseId.toString(), fixture.runId.toString(), fixture.rubricId.toString(),
            fixture.goldenId.toString());
    UUID overlayId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();
    UUID firstSkill = fixture.skillVersion("first");
    UUID secondSkill = fixture.skillVersion("second");
    UUID replacedSkill = fixture.skillVersion("replaced");
    CallerIdentity actor = new CallerIdentity("it", UUID.randomUUID(), "req", "trace");
    ChallengeOverlay overlay = new ChallengeOverlay(overlayId, fixture.courseId, challengeId,
        baseline.id(), "REVIEW_REQUIRED", 1, "INHERITED",
        java.util.List.of(new CalibrationSkillOverlay(firstSkill, "KEEP", null),
            new CalibrationSkillOverlay(secondSkill, "REPLACE", replacedSkill)),
        java.util.List.of(new CalibrationDimensionOverride("zeta", new BigDecimal("0.500")),
            new CalibrationDimensionOverride("alpha", BigDecimal.ZERO)), null);
    hierarchy.saveOverlay(overlay, actor);
    assertThat(jdbc.queryForList("select execution_order from "
        + "llm.challenge_calibration_overlay_skills where overlay_id=? order by execution_order",
        Integer.class, overlayId)).containsExactly(0, 1);
    ChallengeOverlay canonical = new ChallengeOverlay(overlayId, fixture.courseId, challengeId,
        baseline.id(), "REVIEW_REQUIRED", 1, "INHERITED", overlay.skills(),
        java.util.List.of(new CalibrationDimensionOverride("alpha", BigDecimal.ZERO),
            new CalibrationDimensionOverride("zeta", new BigDecimal("0.5"))),
        fixture.goldenId);
    assertThat(hierarchy.findOverlay(fixture.courseId, overlay.challengeId())).contains(canonical);
    assertThat(jdbc.queryForObject("select created_by_user_id from llm.challenge_calibration_overlays "
        + "where overlay_id=?", UUID.class, overlayId)).isEqualTo(actor.delegatedUserId());
    assertThat(jdbc.queryForObject("select updated_by_user_id from llm.challenge_calibration_overlays "
        + "where overlay_id=?", UUID.class, overlayId)).isEqualTo(actor.delegatedUserId());
    String firstJson = jdbc.queryForObject("select overlay::text from llm.challenge_calibration_overlays "
        + "where overlay_id=?", String.class, overlayId);
    var storedDimensions = json.readTree(firstJson).path("dimensions");
    assertThat(storedDimensions.get(0).path("key").asText()).isEqualTo("alpha");
    assertThat(storedDimensions.get(1).path("key").asText()).isEqualTo("zeta");
    assertThat(storedDimensions.get(1).path("weight").decimalValue()
        .compareTo(new BigDecimal("0.500"))).isZero();
    CallerIdentity secondActor = new CallerIdentity("it", UUID.randomUUID(), "req-2", "trace-2");
    ChallengeOverlay reordered = new ChallengeOverlay(overlayId, fixture.courseId, challengeId,
        baseline.id(), "REVIEW_REQUIRED", 2, "INHERITED", overlay.skills(),
        java.util.List.of(new CalibrationDimensionOverride("alpha", BigDecimal.ZERO),
            new CalibrationDimensionOverride("zeta", new BigDecimal("0.500"))), null);
    hierarchy.saveOverlay(reordered, secondActor);
    assertThatThrownBy(() -> hierarchy.saveOverlay(new ChallengeOverlay(overlayId,
        fixture.courseId, challengeId, baseline.id(), "REVIEW_REQUIRED", 2, "INHERITED",
        overlay.skills(), reordered.dimensions(), null), actor))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value())
            .isEqualTo("CALIBRATION_OVERLAY_REVISION_CONFLICT:409"));
    assertThat(jdbc.queryForObject("select overlay::text from llm.challenge_calibration_overlays "
        + "where overlay_id=?", String.class, overlayId)).isEqualTo(firstJson);
    assertThat(hierarchy.findOverlay(fixture.courseId, challengeId).orElseThrow().dimensions())
        .containsExactly(new CalibrationDimensionOverride("alpha", BigDecimal.ZERO),
            new CalibrationDimensionOverride("zeta", new BigDecimal("0.5")));
    assertThat(jdbc.queryForObject("select created_by_user_id from llm.challenge_calibration_overlays "
        + "where overlay_id=?", UUID.class, overlayId)).isEqualTo(actor.delegatedUserId());
    assertThat(jdbc.queryForObject("select updated_by_user_id from llm.challenge_calibration_overlays "
        + "where overlay_id=?", UUID.class, overlayId)).isEqualTo(secondActor.delegatedUserId());
    assertThatThrownBy(() -> hierarchy.saveOverlay(new ChallengeOverlay(overlayId,
        fixture.courseId, challengeId, baseline.id(), "REVIEW_REQUIRED", 3, "INHERITED",
        java.util.List.of(new CalibrationSkillOverlay(firstSkill, "REPLACE", null)),
        reordered.dimensions(), null), secondActor)).isInstanceOf(DataIntegrityViolationException.class);
    assertThat(hierarchy.findOverlay(UUID.randomUUID(), overlay.challengeId())).isEmpty();
  }

  @Test
  void persistsTheChosenGoldenSetAndKeepsItWhenALaterDraftOmitsIt() {
    Fixture fixture = new Fixture();
    CourseBaseline baseline = hierarchy.saveBaseline(new CourseBaseline(UUID.randomUUID(), fixture.courseId,
        fixture.runId, fixture.rubricId, fixture.goldenId, "profile"),
        new CallerIdentity("it", UUID.randomUUID(), "req-baseline", "trace"));
    UUID chosen = fixture.publishedGoldenSet(fixture.courseId, "PUBLISHED");
    UUID overlayId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();
    CallerIdentity actor = new CallerIdentity("it", UUID.randomUUID(), "req", "trace");

    hierarchy.saveOverlay(new ChallengeOverlay(overlayId, fixture.courseId, challengeId, baseline.id(),
        "REVIEW_REQUIRED", 1, "INHERITED", java.util.List.of(), java.util.List.of(), null), actor);
    assertThat(hierarchy.findOverlay(fixture.courseId, challengeId).orElseThrow().goldenSetVersionId())
        .as("a new overlay inherits the Golden Set of its baseline").isEqualTo(fixture.goldenId);

    hierarchy.saveOverlay(new ChallengeOverlay(overlayId, fixture.courseId, challengeId, baseline.id(),
        "REVIEW_REQUIRED", 2, "REPLACED", java.util.List.of(), java.util.List.of(), chosen), actor);
    var replaced = hierarchy.findOverlay(fixture.courseId, challengeId).orElseThrow();
    assertThat(replaced.goldenSetVersionId()).isEqualTo(chosen);
    assertThat(replaced.goldenSetMode()).isEqualTo("REPLACED");

    hierarchy.saveOverlay(new ChallengeOverlay(overlayId, fixture.courseId, challengeId, baseline.id(),
        "REVIEW_REQUIRED", 3, "REPLACED", java.util.List.of(), java.util.List.of(), null), actor);
    assertThat(hierarchy.findOverlay(fixture.courseId, challengeId).orElseThrow().goldenSetVersionId())
        .as("an update that does not mention the Golden Set keeps the chosen one").isEqualTo(chosen);
  }

  @Test
  void onlyPublishedGoldenSetsOfTheCourseAreAvailableToAnOverlay() {
    Fixture fixture = new Fixture();
    UUID published = fixture.publishedGoldenSet(fixture.courseId, "PUBLISHED");
    UUID draft = fixture.publishedGoldenSet(fixture.courseId, "DRAFT");
    UUID otherCourse = fixture.publishedGoldenSet(UUID.randomUUID(), "PUBLISHED");

    assertThat(hierarchy.isPublishedCourseGoldenSet(fixture.courseId, published)).isTrue();
    assertThat(hierarchy.isPublishedCourseGoldenSet(fixture.courseId, draft)).isFalse();
    assertThat(hierarchy.isPublishedCourseGoldenSet(fixture.courseId, otherCourse)).isFalse();
    assertThat(hierarchy.isPublishedCourseGoldenSet(fixture.courseId, UUID.randomUUID())).isFalse();
  }

  @Test
  void findsTheGoldenSetOfABaselineOnlyWithinItsCourse() {
    Fixture fixture = new Fixture();
    CourseBaseline baseline = hierarchy.saveBaseline(new CourseBaseline(UUID.randomUUID(), fixture.courseId,
        fixture.runId, fixture.rubricId, fixture.goldenId, "profile"),
        new CallerIdentity("it", UUID.randomUUID(), "req-baseline", "trace"));

    assertThat(hierarchy.findBaselineGoldenSet(fixture.courseId, baseline.id())).contains(fixture.goldenId);
    assertThat(hierarchy.findBaselineGoldenSet(UUID.randomUUID(), baseline.id())).isEmpty();
    assertThat(hierarchy.findBaselineGoldenSet(fixture.courseId, UUID.randomUUID())).isEmpty();
  }

  @Test
  void rejectsOverlayWhenItsCourseBaselineDoesNotExist() {
    Fixture fixture = new Fixture();
    UUID challengeId = UUID.randomUUID();
    ChallengeOverlay overlay = new ChallengeOverlay(UUID.randomUUID(), fixture.courseId,
        challengeId, UUID.randomUUID(), "REVIEW_REQUIRED", 1, "INHERITED");
    CallerIdentity actor = new CallerIdentity("it", UUID.randomUUID(), "req", "trace");

    assertThatThrownBy(() -> hierarchy.saveOverlay(overlay, actor))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value())
            .isEqualTo("CALIBRATION_BASELINE_NOT_FOUND:409"));
    assertThat(hierarchy.findOverlay(fixture.courseId, challengeId)).isEmpty();
  }

  private final class Fixture {
    private final UUID runId = UUID.randomUUID();
    private final UUID caseId = UUID.randomUUID();
    private final UUID subcriterionId = UUID.randomUUID();
    private final UUID rubricId = UUID.randomUUID();
    private final UUID goldenId = UUID.randomUUID();
    private final UUID deploymentId = UUID.randomUUID();
    private final UUID courseId = UUID.randomUUID();

    private Fixture() {
      // El curso del fixture es propio de la organización de test: el gate del curso y las filas
      // de rúbrica y de corrida heredan esa organización desde el registro.
      ownCourse(courseId);
      // PAR-14 de la organización de test, como lo publica Backoffice: sin umbral la métrica responde 503.
      // La versión crece en cada fixture para que la lectura quede vigente.
      par14.update(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID,
          new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode()
              .put("average", 3.5).put("dimension", 8),
          System.currentTimeMillis());
      UUID rubricFamily = UUID.randomUUID();
      UUID goldenFamily = UUID.randomUUID();
      UUID adapterId = UUID.randomUUID();
      jdbc.update(
          "insert into llm.rubric_families(id,scope,course_id,name,next_version,created_by_user_id, organization_id)"
              + " values (?,'COURSE',?,?,2,?, 'a0000000-0000-4000-8000-000000000001')",
          rubricFamily,
          courseId,
          "metrics-rubric-" + rubricFamily,
          TEACHER);
      jdbc.update(
          "insert into llm.rubric_version_v2(id,family_id,version_no,state,created_by_user_id,"
              + "published_at,name) values (?, ?, 1, 'PUBLISHED', ?, now(), 'Metrics rubric')",
          rubricId,
          rubricFamily,
          TEACHER);
      jdbc.update(
          "insert into llm.rubric_subcriteria(subcriterion_id,rubric_version_id,dimension_key,"
              + "subcriterion_key,label,description,weight,origin,display_order) values "
              + "(? ,?,'CLARITY','detail','Detail','Detail',50,'COURSE',0)",
          subcriterionId,
          rubricId);
      jdbc.update(
          "insert into llm.golden_set_families(id,scope,course_id,name,next_version,created_by_user_id, organization_id)"
              + " values (?,'COURSE',?,?,2,?, 'a0000000-0000-4000-8000-000000000001')",
          goldenFamily,
          courseId,
          "metrics-golden-" + goldenFamily,
          TEACHER);
      jdbc.update(
          "insert into llm.golden_set_versions(id,family_id,version_no,state,created_by_user_id,"
              + "published_at) values (?, ?, 1, 'PUBLISHED', ?, now())",
          goldenId,
          goldenFamily,
          TEACHER);
      jdbc.update(
          "insert into llm.golden_set_cases(id,golden_set_version_id,case_order,transcript,"
              + "challenge_context,author,reference_scores) values (?, ?, 0, "
              + "'[{}]'::jsonb, '{}'::jsonb, 'IT', "
              + "'{\"AUTONOMY\":80,\"CLARITY\":70,\"PROGRESSION\":60,"
              + "\"COMPLIANCE\":90,\"EFFICIENCY\":50}'::jsonb)",
          caseId,
          goldenId);
      jdbc.update(
          "insert into llm.model_adapters(id,provider,created_by_user_id) values (?, ?, ?)",
          adapterId,
          "metrics-adapter-" + adapterId,
          TEACHER);
      jdbc.update(
          "insert into llm.model_deployments(id,adapter_id,model_id,model_version,provider_key)"
              + " values (?, ?, 'metrics-model', 'v1', 'fake')",
          deploymentId,
          adapterId);
      jdbc.update(
          "insert into llm.calibration_runs(id,course_id,rubric_version_id,golden_set_version_id,"
              + "model_deployment_id,reason,created_by_user_id) values (?, ?, ?, ?, ?, 'MANUAL', ?)",
          runId,
          courseId,
          rubricId,
          goldenId,
          deploymentId,
          TEACHER);
    }

    /** Crea un Golden Set (familia y versión) en el curso dado y devuelve el id de la versión. */
    private UUID publishedGoldenSet(UUID course, String state) {
      UUID family = UUID.randomUUID();
      UUID version = UUID.randomUUID();
      jdbc.update(
          "insert into llm.golden_set_families(id,scope,course_id,name,next_version,created_by_user_id, organization_id)"
              + " values (?,'COURSE',?,?,2,?, 'a0000000-0000-4000-8000-000000000001')",
          family, course, "extra-golden-" + family, TEACHER);
      // `state` es un enum de Postgres y solo recibe constantes de este test.
      jdbc.update(
          "insert into llm.golden_set_versions(id,family_id,version_no,state,created_by_user_id,"
              + "published_at) values (?, ?, 1, '" + state + "', ?, "
              + ("PUBLISHED".equals(state) ? "now()" : "null") + ")",
          version, family, TEACHER);
      return version;
    }

    private UUID skillVersion(String suffix) {
      String key = switch (suffix) {
        case "first" -> "code_quality";
        case "second" -> "test_runner";
        default -> "student_autonomy";
      };
      return jdbc.queryForObject("select version.skill_version_id from llm.evaluator_skill_versions "
          + "version join llm.evaluator_skill_artifacts artifact on artifact.artifact_id="
          + "version.artifact_id where artifact.skill_key=? order by version.version_number desc limit 1",
          UUID.class, key);
    }
  }
}
