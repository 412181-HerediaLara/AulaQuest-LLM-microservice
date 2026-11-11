package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.Par14Thresholds;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Tabla caso por caso de una corrida institucional, con el esquema de las métricas de un curso. */
class InstitutionalCalibrationMetricsIT extends AbstractIntegrationIT {
  private static final String METRICS = "/api/llm/admin/institutional-calibration/runs/{run}/metrics";

  @Autowired Par14Thresholds par14;

  @BeforeEach
  void platformPar14() {
    var limits = json.createObjectNode().put("average", 3.5).put("dimension", 8);
    par14.update(null, limits, System.currentTimeMillis());
    par14.update(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID, limits, System.currentTimeMillis());
  }

  /** Corrida terminada con un caso: humano 80, modelo 70 en una dimensión. */
  private UUID run(String stage) {
    return run(stage, UUID.randomUUID());
  }

  private UUID run(String stage, UUID course) {
    UUID family = UUID.randomUUID();
    UUID rubric = UUID.randomUUID();
    UUID goldenFamily = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    UUID goldenCase = UUID.randomUUID();
    UUID run = UUID.randomUUID();
    UUID model = UUID.randomUUID();
    UUID adapter = UUID.randomUUID();
    jdbc.update("insert into llm.rubric_families (id, scope, course_id, name, created_by_user_id)"
        + " values (?, ?, ?, ?, ?)",
        family, stage, "PLATFORM".equals(stage) ? null : course, "RF-" + family, TEACHER);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, state, created_by_user_id,"
        + " published_at, name) values (?,?,1,'PUBLISHED',?, now(), ?)", rubric, family, TEACHER, "R-" + rubric);
    jdbc.update("insert into llm.golden_set_families (id, scope, course_id, name, created_by_user_id, organization_id)"
        + " values (?, ?, ?, ?, ?, ?)",
        goldenFamily, stage, "PLATFORM".equals(stage) ? null : course, "GF-" + goldenFamily, TEACHER, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id)"
        + " values (?,?,1,'DRAFT',?)", golden, goldenFamily, TEACHER);
    jdbc.update("insert into llm.golden_set_cases (id, golden_set_version_id, case_order, transcript,"
        + " challenge_context, author, reference_scores) values (?,?,0,"
        + "'[{\"role\":\"STUDENT\",\"content\":\"hola\"}]', '{\"statement\":\"x\"}', 'test', '{\"autonomy\":80}')",
        goldenCase, golden);
    jdbc.update("update llm.golden_set_versions set state='PUBLISHED', published_at=now() where id=?", golden);
    jdbc.update("insert into llm.model_adapters (id, provider, created_by_user_id) values (?, ?, ?)",
        adapter, "metrics-" + adapter, TEACHER);
    jdbc.update("insert into llm.model_deployments (id, adapter_id, model_id, model_version, provider_key)"
        + " values (?, ?, 'metrics-model', 'v1', 'fake')", model, adapter);
    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id,"
        + " model_deployment_id, state, reason, created_by_user_id, finished_at, stage, organization_id)"
        + " values (?, ?, ?, ?, ?, 'PASSED', 'MANUAL', ?, now(), cast(? as llm.calibration_stage), ?)",
        run, "PLATFORM".equals(stage) ? null : course, rubric, golden, model, TEACHER, stage,
        ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID);
    jdbc.update("insert into llm.calibration_case_results (calibration_run_id, golden_set_case_id, model_scores,"
        + " human_final_score, model_final_score, dimension_errors, final_error)"
        + " values (?, ?, '{\"autonomy\":70}', 80, 70, '{\"autonomy\":10}', 10)", run, goldenCase);
    return run;
  }

  @Test
  void anAdminReadsTheCaseByCaseTableOfAnInstitutionalRun() throws Exception {
    UUID run = run("PLATFORM");

    var response = body(mvc.perform(asHumanAdmin(get(METRICS, run))).andExpect(status().isOk()));

    assertThat(response.path("run_id").asText()).isEqualTo(run.toString());
    var item = response.path("metrics").get(0);
    assertThat(item.path("dimension").asText()).isEqualTo("autonomy");
    assertThat(item.path("case_id").asText()).isNotBlank();
    assertThat(item.path("human_score").decimalValue()).isEqualByComparingTo("80");
    assertThat(item.path("model_score").decimalValue()).isEqualByComparingTo("70");
    assertThat(item.path("absolute_error").decimalValue()).isEqualByComparingTo("10");
    assertThat(item.path("threshold").decimalValue()).isEqualByComparingTo("8");
  }

  @Test
  void aMissingOrNonInstitutionalRunIsNotFound() throws Exception {
    mvc.perform(asHumanAdmin(get(METRICS, UUID.randomUUID()))).andExpect(status().isNotFound());
    mvc.perform(asHumanAdmin(get(METRICS, run("COURSE")))).andExpect(status().isNotFound());
  }

  @Test
  void aRunOfACourseOfAnotherOrganizationIsNotFound() throws Exception {
    UUID foreignCourse = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)",
        foreignCourse, UUID.randomUUID());
    UUID foreignRun = run("COURSE", foreignCourse);

    mvc.perform(asHumanAdmin(get(METRICS, foreignRun))).andExpect(status().isNotFound());
  }

  @Test
  void someoneWithoutTheInstitutionalScopeIsForbidden() throws Exception {
    UUID run = run("PLATFORM");

    mvc.perform(asTeacher(get(METRICS, run), UUID.randomUUID())).andExpect(status().isForbidden());
  }
}
