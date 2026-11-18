package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationMetricsRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationHierarchyRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CourseBaseline;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationMetric;
import java.math.BigDecimal;
import java.util.UUID;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {"llm.calibration.verdict.max-mean-error=3.5", "llm.calibration.verdict.max-dimension-error=8"})
class CalibrationMetricsRepositoryIT extends AbstractIntegrationIT {
  @Autowired CalibrationMetricsRepository metrics;
  @Autowired CalibrationHierarchyRepository hierarchy;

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
  void persistsAndReadsTheBaselineByCourseScopedKeys() {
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
    assertThat(hierarchy.findBaseline(UUID.randomUUID(), fixture.runId)).isEmpty();
    assertThat(hierarchy.saveBaseline(baseline, baselineActor)).isEqualTo(savedBaseline);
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
  }
}
