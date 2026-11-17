package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Two organizations author institutional content on the same deployment: neither sees nor
 * changes the other's rubric templates, golden sets or institutional profile, both read the
 * catalog, and editing the catalog creates a row of one's own. */
@org.springframework.test.context.TestPropertySource(properties = {
    "llm.evaluation.detailed-prompt.enabled=true",
    "llm.evaluation.detailed-prompt.poll-delay-ms=3600000"})
class InstitutionalOrganizationIsolationIT extends AbstractIntegrationIT {
  /** Plantilla de catálogo sembrada por V14. */
  private static final UUID CATALOG_TEMPLATE = UUID.fromString("10000000-0000-0000-0000-000000000002");
  private static final UUID CATALOG_FAMILY = UUID.fromString("10000000-0000-0000-0000-000000000001");

  @org.springframework.beans.factory.annotation.Autowired
  ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillRepository skills;
  @org.springframework.beans.factory.annotation.Autowired
  ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.SkillIncidentReprocessingRepository reprocessing;

  private final UUID other = UUID.randomUUID();
  private final UUID otherRubricFamily = UUID.randomUUID();
  private final UUID otherRubric = UUID.randomUUID();
  private final UUID otherGoldenFamily = UUID.randomUUID();
  private final UUID otherGolden = UUID.randomUUID();

  @BeforeEach
  void seedOtherOrganization() {
    jdbc.update("insert into llm.rubric_families (id, scope, name, created_by_user_id, organization_id)"
        + " values (?, 'PLATFORM', ?, ?, ?)", otherRubricFamily, "Ajena " + otherRubricFamily, TEACHER, other);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, name, state, created_by_user_id,"
        + " published_at) values (?, ?, 1, 'Ajena', 'PUBLISHED', ?, now())", otherRubric, otherRubricFamily, TEACHER);
    jdbc.update("insert into llm.golden_set_families (id, scope, name, created_by_user_id, organization_id)"
        + " values (?, 'PLATFORM', ?, ?, ?)", otherGoldenFamily, "Ajeno " + otherGoldenFamily, TEACHER, other);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, created_by_user_id)"
        + " values (?, ?, 1, ?)", otherGolden, otherGoldenFamily, TEACHER);
    jdbc.update("insert into llm.institutional_calibration_profiles (organization_id, golden_set_version_id,"
        + " rubric_version_id, configured_by_user_id) values (?, ?, ?, ?)", other, otherGolden, otherRubric, TEACHER);
  }

  @AfterEach
  void removeOtherOrganization() {
    jdbc.update("delete from llm.institutional_calibration_profiles where organization_id = ?", other);
    // Una versión publicada no se borra (trigger): las familias quedan dadas de baja.
    jdbc.update("update llm.golden_set_families set deleted_at = now() where id = ?", otherGoldenFamily);
    jdbc.update("update llm.rubric_families set deleted_at = now() where id = ?", otherRubricFamily);
  }

  @Test
  void anotherOrganizationsRubricTemplateIsNotListedAndAnswersLikeAMissingOne() throws Exception {
    var list = call(asHumanAdmin(get("/api/llm/admin/rubric-templates")));
    assertThat(list.getStatus()).isEqualTo(200);
    assertThat(list.getContentAsString()).doesNotContain(otherRubric.toString()).contains(CATALOG_TEMPLATE.toString());

    assertThat(call(asHumanAdmin(get("/api/llm/admin/rubric-templates/" + otherRubric))).getStatus()).isEqualTo(404);
    assertThat(call(asHumanAdmin(delete("/api/llm/admin/rubric-templates/" + otherRubric))).getStatus())
        .isEqualTo(404);
    assertThat(call(asHumanAdmin(post("/api/llm/admin/rubric-templates/" + otherRubric + "/next-version")))
        .getStatus()).isEqualTo(404);
    assertThat(jdbc.queryForObject("select deleted_at is null from llm.rubric_families where id = ?",
        Boolean.class, otherRubricFamily)).isTrue();
    assertThat(call(asHumanAdminOf(other, get("/api/llm/admin/rubric-templates/" + otherRubric))).getStatus())
        .isEqualTo(200);
  }

  @Test
  void editingTheCatalogTemplateCreatesARowOfTheOrganization() throws Exception {
    var created = call(asHumanAdmin(post("/api/llm/admin/rubric-templates/" + CATALOG_TEMPLATE + "/next-version")));
    assertThat(created.getStatus()).as(created.getContentAsString()).isEqualTo(201);
    UUID version = UUID.fromString(json.readTree(created.getContentAsString()).path("id").asText());

    assertThat(jdbc.queryForObject("select f.organization_id from llm.rubric_version_v2 v join llm.rubric_families f"
        + " on f.id = v.family_id where v.id = ?", UUID.class, version)).isEqualTo(TestOrganization.ID);
    assertThat(jdbc.queryForObject("select organization_id from llm.rubric_families where id = ?",
        UUID.class, CATALOG_FAMILY)).isNull();
    assertThat(call(asHumanAdminOf(other, get("/api/llm/admin/rubric-templates/" + version))).getStatus())
        .isEqualTo(404);
  }

  @Test
  void editingTheCatalogTemplateTwiceKeepsOneFamilyOfTheOrganization() throws Exception {
    UUID first = nextVersionOfTheCatalog();
    UUID second = nextVersionOfTheCatalog();

    var families = jdbc.queryForList("select distinct v.family_id from llm.rubric_version_v2 v where v.id in (?, ?)",
        UUID.class, first, second);
    assertThat(families).as("las dos versiones siguen en la misma familia").hasSize(1);
    assertThat(jdbc.queryForObject("select count(*) from llm.rubric_families f where f.scope = 'PLATFORM'"
        + " and f.deleted_at is null and f.organization_id = ? and f.name = (select name from"
        + " llm.rubric_families where id = ?)", Integer.class, TestOrganization.ID, CATALOG_FAMILY))
        .as("una sola familia propia derivada del catálogo").isEqualTo(1);
    assertThat(jdbc.queryForObject("select count(distinct version_no) from llm.rubric_version_v2 where id in (?, ?)",
        Integer.class, first, second)).as("números de versión distintos").isEqualTo(2);
  }

  private UUID nextVersionOfTheCatalog() throws Exception {
    var created = call(asHumanAdmin(post("/api/llm/admin/rubric-templates/" + CATALOG_TEMPLATE + "/next-version")));
    assertThat(created.getStatus()).as(created.getContentAsString()).isEqualTo(201);
    return UUID.fromString(json.readTree(created.getContentAsString()).path("id").asText());
  }

  @Test
  void anotherOrganizationsGoldenSetIsNotListedAndAnswersLikeAMissingOne() throws Exception {
    var list = call(asHumanAdmin(get("/api/llm/admin/golden-sets")));
    assertThat(list.getStatus()).isEqualTo(200);
    assertThat(list.getContentAsString()).doesNotContain(otherGolden.toString());

    assertThat(call(asHumanAdmin(get("/api/llm/admin/golden-sets/" + otherGolden))).getStatus()).isEqualTo(404);
    assertThat(call(asHumanAdmin(delete("/api/llm/admin/golden-sets/" + otherGolden))).getStatus()).isEqualTo(404);
    assertThat(jdbc.queryForObject("select deleted_at is null from llm.golden_set_versions where id = ?",
        Boolean.class, otherGolden)).isTrue();
  }

  @Test
  void eachOrganizationReadsOnlyItsInstitutionalProfile() throws Exception {
    var others = call(asHumanAdminOf(other, get("/api/llm/admin/institutional-calibration/profile")));
    assertThat(others.getStatus()).isEqualTo(200);
    assertThat(others.getContentAsString()).contains(otherGolden.toString());

    var own = call(asHumanAdmin(get("/api/llm/admin/institutional-calibration/profile")));
    assertThat(own.getContentAsString()).doesNotContain(otherGolden.toString());
    assertThat(call(asHumanAdmin(post("/api/llm/admin/institutional-calibration/profile")
        .content("{\"goldenSetVersionId\":\"" + otherGolden + "\",\"rubricVersionId\":\"" + otherRubric + "\"}")))
        .getStatus()).isEqualTo(409);
  }

  @Test
  void anotherOrganizationsSkillIsInvisibleAndTheCatalogIsShared() {
    String key = "ajena-" + other.toString().substring(0, 8);
    jdbc.update("insert into llm.evaluator_skills (skill_key, name, description, tool_type, system_instruction,"
        + " organization_id) values (?, 'Ajena', 'd', 'STATIC_ANALYSIS', 'i', ?)", key, other);
    try {
      assertThat(skills.findByKey(key)).isEmpty();
      assertThat(skills.listCatalog()).extracting("skillKey").doesNotContain(key).contains("code_quality");
      assertThat(skills.allKeysExist(java.util.List.of(key))).isFalse();
    } finally {
      jdbc.update("delete from llm.evaluator_skills where skill_key = ?", key);
    }
  }

  @Test
  void aSkillKeyOfAnotherOrganizationIsNeitherRevealedNorOverwritten() {
    String key = "ajena-" + other.toString().substring(0, 8);
    String cloneKey = null;
    jdbc.update("insert into llm.evaluator_skills (skill_key, name, description, tool_type, system_instruction,"
        + " organization_id) values (?, 'Ajena', 'd', 'STATIC_ANALYSIS', 'i', ?)", key, other);
    try {
      var cloned = skills.cloneSkill("code_quality", key, "Copia", TEACHER);
      cloneKey = cloned.skillKey();

      assertThat(cloned.skillKey()).isNotEqualTo(key).startsWith(key);
      assertThat(jdbc.queryForObject("select name from llm.evaluator_skills where skill_key = ?", String.class, key))
          .isEqualTo("Ajena");
      assertThat(skills.findByKey(cloned.skillKey())).isPresent();
    } finally {
      // La copia es PRIVATE y su autora es TEACHER, así que aparece en su catálogo: si queda
      // viva, el siguiente IT que lista skills ve una quinta entrada.
      jdbc.update("delete from llm.evaluator_skill_clone_audits where actor_user_id = ?", TEACHER);
      if (cloneKey != null) {
        String versions = "select v.skill_version_id from llm.evaluator_skill_versions v"
            + " join llm.evaluator_skill_artifacts a on a.artifact_id = v.artifact_id"
            + " where a.skill_key = '" + cloneKey + "'";
        jdbc.update("delete from llm.evaluator_skill_catalog_courses where skill_version_id in (" + versions + ")");
        jdbc.update("delete from llm.evaluator_skill_version_tags where skill_version_id in (" + versions + ")");
        jdbc.update("delete from llm.evaluator_skill_version_favorites where skill_version_id in (" + versions + ")");
        jdbc.update("update llm.evaluator_skill_versions set source_skill_version_id = null"
            + " where skill_version_id in (" + versions + ")");
        jdbc.update("delete from llm.evaluator_skill_versions where skill_version_id in (" + versions + ")");
        jdbc.update("delete from llm.evaluator_skill_artifacts where skill_key = ?", cloneKey);
        jdbc.update("delete from llm.evaluator_skills where skill_key = ?", cloneKey);
      }
      jdbc.update("delete from llm.evaluator_skills where skill_key = ?", key);
    }
  }

  @Test
  void anotherOrganizationsIncidentIsInvisibleToTheReprocessing() throws Exception {
    UUID incident = UUID.randomUUID();
    jdbc.update("insert into llm.evaluator_incidents (organization_id, id, status, reason_code, resolved_at)"
        + " values (?, ?, 'RESOLVED', 'SKILL_INCIDENT', now())", other, incident);
    try {
      assertThat(reprocessing.findIncident(incident)).isEmpty();
      for (UUID id : java.util.List.of(incident, UUID.randomUUID())) {
        assertThat(call(asHumanAdmin(post("/api/llm/admin/skill-incidents/" + id + "/reprocess")
            .header("X-Request-Id", "organization-regression")
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .header("traceparent", "00-0123456789abcdef0123456789abcdef-0123456789abcdef-01")
            .content("{\"origin_skill_version_id\":\"" + UUID.randomUUID()
                + "\",\"target_attempt_id\":\"" + UUID.randomUUID() + "\",\"reason\":\"audit\"}")))
            .getStatus()).isEqualTo(404);
      }
      jdbc.update("update llm.evaluator_incidents set organization_id = ? where id = ?", TestOrganization.ID, incident);
      assertThat(reprocessing.findIncident(incident)).isPresent();
    } finally {
      jdbc.update("delete from llm.evaluator_incidents where id = ?", incident);
    }
  }

  @Test
  void anotherOrganizationsDetailedPromptAndRunMetricsAnswerLikeMissingOnes() throws Exception {
    UUID run = UUID.randomUUID();
    UUID draft = UUID.randomUUID();
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, name, user_prompt, created_by_user_id)"
        + " values (?, ?, 2, 'Ajena borrador', 'Prompt ajeno', ?)", draft, otherRubricFamily, TEACHER);
    jdbc.update("insert into llm.calibration_runs (id, rubric_version_id, golden_set_version_id, model_deployment_id,"
        + " state, reason, progress, created_by_user_id, stage, organization_id, finished_at) values"
        + " (?, ?, ?, ?, 'PASSED', 'MANUAL', 100, ?, 'PLATFORM', ?, now())",
        run, otherRubric, otherGolden, fakeDeployment("evaluator"), TEACHER, other);
    try {
      String prompt = "/api/llm/admin/rubric-templates/" + draft + "/detailed-prompt";
      String metrics = "/api/llm/admin/institutional-calibration/runs/" + run + "/metrics";

      assertThat(call(asHumanAdmin(get(prompt))).getStatus()).isEqualTo(404);
      assertThat(call(asHumanAdminOf(other, get(prompt))).getStatus()).isEqualTo(200);
      assertThat(call(asHumanAdmin(get(metrics))).getStatus()).isEqualTo(404);
      assertThat(call(asHumanAdminOf(other, get(metrics))).getStatus()).isNotEqualTo(404);
    } finally {
      jdbc.update("delete from llm.calibration_runs where id = ?", run);
    }
  }

  private MockHttpServletResponse call(MockHttpServletRequestBuilder request) throws Exception {
    return mvc.perform(request).andReturn().getResponse();
  }
}
