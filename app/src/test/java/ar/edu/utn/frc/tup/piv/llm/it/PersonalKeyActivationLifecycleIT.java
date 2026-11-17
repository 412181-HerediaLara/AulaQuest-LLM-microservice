package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.RecommendedModels;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Fase 3 de punta a punta por HTTP y sobre la base real: términos, reemplazo, desactivación por rol,
 * tope por alumno y baja del ADMIN. En los tests rigen los términos de prueba v1 (vieja) y v2 (vigente). */
class PersonalKeyActivationLifecycleIT extends AbstractIntegrationIT {
  private static final String TABLE = "llm.personal_key_course_activation";
  private static final String EVENTS = "llm.personal_key_activation_events";

  @Test
  void theCurrentTermsAreServedWithTheirVersion() throws Exception {
    var terms = call(UUID.randomUUID(), "PROFESSOR", get("/api/llm/personal-keys/terms"), 200);

    assertThat(terms.path("version").asText()).isEqualTo("v2");
    assertThat(terms.path("text").asText()).contains("Segunda versión de prueba");
  }

  @Test
  void activatingNeedsTheCurrentTermsAndSavesTheVersionAndTheMoment() throws Exception {
    var course = course();
    var teacher = teacher(course);
    String path = keys(course) + "/tutor";

    var missing = call(teacher.id(), "PROFESSOR", put(path).content(body(teacher.tutorModel(), null)), 422);
    assertThat(missing.path("code").asText()).isEqualTo("LLM_PERSONAL_KEY_TERMS_REQUIRED");
    var old = call(teacher.id(), "PROFESSOR", put(path).content(body(teacher.tutorModel(), "v1")), 422);
    assertThat(old.path("code").asText()).isEqualTo("LLM_PERSONAL_KEY_TERMS_REQUIRED");
    assertThat(rows(course)).isEmpty();

    var done = call(teacher.id(), "PROFESSOR", put(path).content(body(teacher.tutorModel(), "v2")), 200);

    assertThat(done.path("terms_version").asText()).isEqualTo("v2");
    assertThat(done.path("terms_accepted_at").asText()).isNotBlank();
    var row = jdbc.queryForMap("select terms_version, terms_accepted_at is not null accepted from " + TABLE
        + " where course_cohort_id = ?", course);
    assertThat(row).containsEntry("terms_version", "v2").containsEntry("accepted", true);
  }

  @Test
  void codeAgentActivationRequiresTermsAndAllowsReplacementAndStudentCap() throws Exception {
    var course = course();
    var first = teacher(course);
    var second = teacher(course);
    String path = keys(course) + "/code_agent";
    var missing = call(first.id(), "PROFESSOR", put(path).content(body(first.tutorModel(), null)), 422);
    assertThat(missing.path("code").asText()).isEqualTo("LLM_PERSONAL_KEY_TERMS_REQUIRED");
    call(first.id(), "PROFESSOR", put(path).content(body(first.tutorModel(), "v2")), 200);
    call(first.id(), "PROFESSOR", patch(path + "/student-cap")
        .content("{\"student_cap_usd\":4,\"student_cap_period\":\"COURSE\"}"), 200);
    call(second.id(), "PROFESSOR", put(path).content(body(second.tutorModel(), "v2", true)), 200);
    assertThat(enabledOwners(course)).containsExactly(second.id());
    assertThat(rows(course)).hasSize(2);
  }

  @Test
  void replacingAnotherTeachersKeyNeedsConfirmationAndKeepsTheOldRowDeactivated() throws Exception {
    var course = course();
    var first = teacher(course);
    var second = teacher(course);
    String path = keys(course) + "/tutor";
    call(first.id(), "PROFESSOR", put(path).content(body(first.tutorModel(), "v2")), 200);

    var refused = call(second.id(), "PROFESSOR", put(path).content(body(second.tutorModel(), "v2")), 409);
    assertThat(refused.path("code").asText()).isEqualTo("LLM_PERSONAL_KEY_REPLACE_CONFIRMATION_REQUIRED");
    assertThat(enabledOwners(course)).containsExactly(first.id());

    call(second.id(), "PROFESSOR", put(path).content(body(second.tutorModel(), "v2", true)), 200);

    assertThat(enabledOwners(course)).containsExactly(second.id());
    assertThat(rows(course)).as("la anterior se conserva, no se borra").hasSize(2);
    assertThat(jdbc.queryForMap("select enabled, deactivation_reason, deactivated_by from " + TABLE
        + " where course_cohort_id = ? and owner_user_id = ?", course, first.id()))
        .containsEntry("enabled", false).containsEntry("deactivation_reason", "REPLACED_BY_NEW_ACTIVATION")
        .containsEntry("deactivated_by", second.id());
    assertThat(events(course)).containsExactlyInAnyOrder("ACTIVATED", "REPLACED", "ACTIVATED");
  }

  @Test
  void onlyTheOwnerDeactivatesTheCourseKeyAndAnotherTeacherGets403() throws Exception {
    var course = course();
    var owner = teacher(course);
    var other = teacher(course);
    String path = keys(course) + "/tutor";
    call(owner.id(), "PROFESSOR", put(path).content(body(owner.tutorModel(), "v2")), 200);

    var forbidden = call(other.id(), "PROFESSOR", delete(path), 403);
    assertThat(forbidden.path("code").asText()).isEqualTo("LLM_PERSONAL_KEY_DEACTIVATION_FORBIDDEN");
    assertThat(enabledOwners(course)).containsExactly(owner.id());

    call(owner.id(), "PROFESSOR", delete(path), 204);

    assertThat(enabledOwners(course)).isEmpty();
    assertThat(jdbc.queryForMap("select enabled, deactivated_by, deactivation_reason from " + TABLE
        + " where course_cohort_id = ?", course))
        .containsEntry("enabled", false).containsEntry("deactivated_by", owner.id())
        .containsEntry("deactivation_reason", "DEACTIVATED_BY_USER");
    assertThat(events(course)).containsExactly("ACTIVATED", "DEACTIVATED");
  }

  @Test
  void eachTeacherDeactivatesOnlyTheirOwnGenerator() throws Exception {
    var course = course();
    var first = teacher(course);
    var second = teacher(course);
    String path = keys(course) + "/generator";
    call(first.id(), "PROFESSOR", put(path).content(body(first.generatorModel(), "v2")), 200);
    call(second.id(), "PROFESSOR", put(path).content(body(second.generatorModel(), "v2")), 200);

    call(second.id(), "PROFESSOR", delete(path), 204);

    assertThat(enabledOwners(course)).containsExactly(first.id());
  }

  @Test
  void onlyTheOwnerChangesTheStudentCapAndItCanBeRemoved() throws Exception {
    var course = course();
    var owner = teacher(course);
    var other = teacher(course);
    String path = keys(course) + "/tutor";
    call(owner.id(), "PROFESSOR", put(path).content("{\"model_deployment_id\":\"" + owner.tutorModel()
        + "\",\"accept_terms_version\":\"v2\",\"student_cap_usd\":1.5,\"student_cap_period\":\"WEEK\"}"), 200);
    assertThat(jdbc.queryForObject("select student_cap_period from " + TABLE + " where course_cohort_id = ?",
        String.class, course)).isEqualTo("WEEK");

    call(other.id(), "PROFESSOR", patch(path + "/student-cap")
        .content("{\"student_cap_usd\":9,\"student_cap_period\":\"MONTH\"}"), 403);
    var changed = call(owner.id(), "PROFESSOR", patch(path + "/student-cap")
        .content("{\"student_cap_usd\":4,\"student_cap_period\":\"COURSE\"}"), 200);
    assertThat(changed.path("student_cap_usd").asDouble()).isEqualTo(4.0);
    assertThat(changed.path("student_cap_period").asText()).isEqualTo("COURSE");
    call(owner.id(), "PROFESSOR", patch(path + "/student-cap").content("{\"student_cap_usd\":4}"), 422);

    var removed = call(owner.id(), "PROFESSOR", patch(path + "/student-cap").content("{}"), 200);
    assertThat(removed.path("student_cap_usd").isNull() || removed.path("student_cap_usd").isMissingNode()).isTrue();
    assertThat(jdbc.queryForObject("select student_cap_usd is null from " + TABLE + " where course_cohort_id = ?",
        Boolean.class, course)).isTrue();
    assertThat(events(course)).containsExactly("ACTIVATED", "CAP_CHANGED", "CAP_CHANGED");
  }

  @Test
  void theAdminDeactivatesWithAReasonAndTeachersCannotUseThatRoute() throws Exception {
    var course = course();
    var owner = teacher(course);
    String admin = "/api/llm/admin/courses/" + course + "/personal-keys/tutor/deactivate";
    call(owner.id(), "PROFESSOR", put(keys(course) + "/tutor").content(body(owner.tutorModel(), "v2")), 200);

    call(owner.id(), "PROFESSOR", post(admin).content("{\"reason\":\"x\"}"), 403);
    UUID administrator = UUID.randomUUID();
    call(administrator, "ADMIN", post(admin).content("{\"reason\":\"  \"}"), 400);
    assertThat(enabledOwners(course)).containsExactly(owner.id());

    var done = call(administrator, "ADMIN", post(admin).content("{\"reason\":\"Uso indebido\"}"), 200);

    assertThat(done.path("enabled").asBoolean()).isFalse();
    assertThat(done.path("deactivation_reason").asText()).isEqualTo("Uso indebido");
    assertThat(done.path("deactivated_by").asText()).isEqualTo(administrator.toString());
    assertThat(done.path("owner_user_id").asText()).isEqualTo(owner.id().toString());
    assertThat(enabledOwners(course)).isEmpty();
    assertThat(rows(course)).hasSize(1);
    assertThat(jdbc.queryForMap("select actor_user_id, reason from " + EVENTS
        + " where course_cohort_id = ? and event_type = 'DEACTIVATED'", course))
        .containsEntry("actor_user_id", administrator).containsEntry("reason", "Uso indebido");
    call(administrator, "ADMIN", post(admin).content("{\"reason\":\"otra vez\"}"), 422);
  }

  @Test
  void anAdminOfAnotherOrganizationCannotDeactivateTheKeyOfThisCourse() throws Exception {
    var course = course();
    ownCourse(course);
    var owner = teacher(course);
    call(owner.id(), "PROFESSOR", put(keys(course) + "/tutor").content(body(owner.tutorModel(), "v2")), 200);
    int events = events(course).size();

    var response = mvc.perform(asHumanAdminOf(UUID.randomUUID(),
        post("/api/llm/admin/courses/" + course + "/personal-keys/tutor/deactivate")
            .content("{\"reason\":\"intento cruzado\"}"))).andReturn().getResponse();

    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(404);
    assertThat(enabledOwners(course)).containsExactly(owner.id());
    assertThat(events(course)).hasSize(events);
  }

  private UUID course() {
    UUID course = UUID.randomUUID();
    CURSOS_DEL_DOCENTE.add(course);
    CURSOS_CON_PROFESSOR.add(course);
    return course;
  }

  private static String keys(UUID course) {
    return "/api/llm/courses/" + course + "/personal-keys";
  }

  // Un docente con una key propia y un modelo recomendado para el tutor y otro para el generador.
  private Teacher teacher(UUID course) throws Exception {
    UUID id = UUID.randomUUID();
    String key = call(id, "PROFESSOR", post("/api/llm/me/provider-credentials")
        .content("{\"provider_key\":\"fake\",\"display_name\":\"Synthetic " + id
            + "\",\"configuration\":{},\"secrets\":{}}"), 200).path("id").asText();
    call(id, "PROFESSOR", post("/api/llm/me/provider-credentials/" + key + "/connection-test"), 200);
    String tutor = register(id, key, "fake-tutor-valid");
    String generator = register(id, key, "fake-evaluator-valid");
    jdbc.update("update llm.model_deployments set model_id=? where id=?::uuid",
        recommended(ModelFunction.TUTOR), tutor);
    jdbc.update("update llm.model_deployments set model_id=? where id=?::uuid",
        recommended(ModelFunction.GENERATOR), generator);
    return new Teacher(id, tutor, generator);
  }

  private String register(UUID teacher, String key, String modelId) throws Exception {
    return call(teacher, "PROFESSOR", post("/api/llm/me/provider-credentials/" + key + "/models")
        .content("{\"model_id\":\"" + modelId + "\"}"), 200).path("id").asText();
  }

  private static String recommended(ModelFunction function) {
    return RecommendedModels.recommendedFor(function).stream().findFirst()
        .orElseThrow(() -> new IllegalStateException("Sin modelo recomendado para " + function));
  }

  private static String body(String deployment, String terms) {
    return body(deployment, terms, false);
  }

  private static String body(String deployment, String terms, boolean replace) {
    return "{\"model_deployment_id\":\"" + deployment + "\""
        + (terms == null ? "" : ",\"accept_terms_version\":\"" + terms + "\"")
        + (replace ? ",\"replace\":true" : "") + "}";
  }

  private List<Object> enabledOwners(UUID course) {
    return jdbc.queryForList("select owner_user_id from " + TABLE + " where course_cohort_id = ? and enabled",
        Object.class, course);
  }

  private List<String> rows(UUID course) {
    return jdbc.queryForList("select function from " + TABLE + " where course_cohort_id = ?", String.class, course);
  }

  private List<String> events(UUID course) {
    return jdbc.queryForList("select event_type from " + EVENTS + " where course_cohort_id = ?"
        + " order by occurred_at, id", String.class, course);
  }

  private JsonNode call(UUID user, String role, MockHttpServletRequestBuilder request, int status) throws Exception {
    if ("ADMIN".equals(role)) {
      USUARIOS_ADMIN.add(user.toString());
    }
    var response = mvc.perform(request.header("X-Principal-Type", "user").header("X-User-Id", user)
        .header("X-User-Roles", role).contentType(MediaType.APPLICATION_JSON)).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    String content = response.getContentAsString();
    return content.isBlank() ? json.createObjectNode() : json.readTree(content);
  }

  private record Teacher(UUID id, String tutorModel, String generatorModel) { }
}
