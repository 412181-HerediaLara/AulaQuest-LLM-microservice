package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FallbackCapPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PendingModeChange;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** GET /courses/{id}/ai-functions contra Postgres: estado efectivo según el resolver único, cambio pendiente,
 * saldo del respaldo y la activación de quien mira, sin la de otro docente ni la de otra organización. */
@Transactional
class CourseAiFunctionsIT extends AbstractIntegrationIT {
  private static final UUID ADMIN = UUID.fromString("b0000000-0000-4000-8000-00000000000b");
  private static final String MODEL = "openai/gpt-oss-120b";

  @Autowired private FunctionPolicyPort policies;
  @Autowired private FallbackSpendPort spend;
  @Autowired private JdbcTemplate jdbc;

  private static MockHttpServletRequestBuilder as(UUID user, MockHttpServletRequestBuilder request) {
    return request.header("X-Principal-Type", "user").header("X-User-Id", user.toString())
        .header("X-User-Roles", "PROFESSOR").header("X-Organization-Id", TestOrganization.ID.toString())
        .contentType(MediaType.APPLICATION_JSON);
  }

  private JsonNode call(UUID user, MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(as(user, request)).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    String body = response.getContentAsString();
    return body.isEmpty() ? json.nullNode() : json.readTree(body);
  }

  private UUID course() {
    UUID course = UUID.randomUUID();
    CURSOS_DEL_DOCENTE.add(course);
    CURSOS_CON_PROFESSOR.add(course);
    ownCourse(course);
    return course;
  }

  private JsonNode item(JsonNode page, String function) {
    for (JsonNode item : page.get("items")) {
      if (function.equals(item.get("function").asText())) {
        return item;
      }
    }
    throw new AssertionError("Falta la función " + function + " en " + page);
  }

  private JsonNode panel(UUID user, UUID course) throws Exception {
    return call(user, get("/api/llm/courses/" + course + "/ai-functions"), 200);
  }

  private static FunctionAvailabilityPolicy policy(ModelFunction function, FunctionMode mode, BigDecimal cap) {
    return new FunctionAvailabilityPolicy(TestOrganization.ID, function, mode, true, cap,
        cap == null ? null : FallbackCapPeriod.MONTH, 72, null, 0, ADMIN, null);
  }

  // Una key personal propia con un modelo recomendado, lista para activar.
  private String personalModel(UUID teacher) throws Exception {
    String credential = call(teacher, post("/api/llm/me/provider-credentials").content(
        "{\"provider_key\":\"fake\",\"display_name\":\"Key " + UUID.randomUUID()
            + "\",\"configuration\":{},\"secrets\":{}}"), 200).get("id").asText();
    String model = call(teacher, post("/api/llm/me/provider-credentials/" + credential + "/models")
        .content("{\"model_id\":\"fake-tutor-valid\"}"), 200).get("id").asText();
    jdbc.update("update llm.model_deployments set model_id=? where id=?::uuid", MODEL, model);
    return model;
  }

  @Test
  void aCourseWithoutPoliciesIsAllOrganizationWithoutPendingChanges() throws Exception {
    // La base se comparte entre clases: otra IT puede dejar AUTHORING asignado. Se revierte con la transacción.
    jdbc.update("delete from llm.function_model_config where function = 'authoring'");
    UUID course = course();
    var page = panel(UUID.randomUUID(), course);

    List<String> functions = new ArrayList<>();
    page.get("items").forEach(entry -> functions.add(entry.get("function").asText()));
    assertThat(functions).doesNotContain("SOCIAL_MODERATION", "SOCIAL_MODERATION_QUEUE", "SOCIAL_MODERATION_BATCH")
        .contains("TUTOR", "EVALUATOR", "EMBEDDING", "GENERATOR", "AGENT");
    page.get("items").forEach(entry -> {
      assertThat(entry.get("effective_mode").asText()).isEqualTo("ORGANIZATION");
      assertThat(entry.has("unavailable_reason")).isFalse();
      assertThat(entry.has("pending_change")).isFalse();
      assertThat(entry.has("activation")).isFalse();
      assertThat(entry.get("fallback").get("enabled").asBoolean()).isEqualTo(!"GENERATOR".equals(
          entry.get("function").asText()));
      assertThat(entry.get("fallback").has("remaining_usd")).isFalse();
    });
    assertThat(item(page, "EVALUATOR").get("effective_status").asText()).isEqualTo("AVAILABLE");
    // AUTHORING no tiene modelo asignado en el entorno de test.
    assertThat(item(page, "AUTHORING").get("effective_status").asText()).isEqualTo("UNAVAILABLE");
  }

  @Test
  void theAgentHasItsOwnModelAndPolicyAndNeverBorrowsTheTutorOnes() throws Exception {
    UUID course = course();
    jdbc.update("delete from llm.function_model_config where function = 'agent'");
    policies.save(policy(ModelFunction.TUTOR, FunctionMode.ORGANIZATION, new BigDecimal("5.0000")));

    var withoutModel = panel(UUID.randomUUID(), course);

    assertThat(item(withoutModel, "TUTOR").get("effective_status").asText()).isEqualTo("AVAILABLE");
    assertThat(item(withoutModel, "AGENT").get("effective_status").asText())
        .as("sin modelo propio el agente queda apagado aunque el tutor tenga").isEqualTo("UNAVAILABLE");
    assertThat(item(withoutModel, "AGENT").get("fallback").has("cap_usd"))
        .as("el tope de respaldo del tutor ya no es el del agente").isFalse();

    jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled)"
        + " select organization_id, 'agent', model_deployment_id, true from llm.function_model_config"
        + " where function = 'tutor' and organization_id = ?", TestOrganization.ID);
    policies.save(policy(ModelFunction.AGENT, FunctionMode.TEACHER_KEY_ONLY, null));

    var withModel = panel(UUID.randomUUID(), course);

    assertThat(item(withModel, "AGENT").get("effective_mode").asText()).isEqualTo("TEACHER_KEY_ONLY");
    assertThat(item(withModel, "AGENT").get("effective_status").asText()).isEqualTo("UNAVAILABLE");
    assertThat(item(withModel, "TUTOR").get("effective_mode").asText())
        .as("el modo del agente no cambia el del tutor").isEqualTo("ORGANIZATION");
    assertThat(item(withModel, "TUTOR").get("effective_status").asText()).isEqualTo("AVAILABLE");
  }

  @Test
  void teacherKeyOnlyWithoutAnActivationIsUnavailableAndTheFallbackShowsItsBalance() throws Exception {
    UUID course = course();
    policies.save(policy(ModelFunction.EVALUATOR, FunctionMode.TEACHER_KEY_ONLY, new BigDecimal("5.0000")));
    var key = new FallbackSpendPort.Key(TestOrganization.ID, course, ModelFunction.EVALUATOR,
        FunctionPolicyContext.periodKey(FallbackCapPeriod.MONTH, Instant.now()));
    assertThat(spend.reserve(key, new BigDecimal("5.0000"), new BigDecimal("2.0000"))).isTrue();

    var evaluator = item(panel(UUID.randomUUID(), course), "EVALUATOR");

    assertThat(evaluator.get("effective_status").asText()).isEqualTo("UNAVAILABLE");
    assertThat(evaluator.get("effective_mode").asText()).isEqualTo("TEACHER_KEY_ONLY");
    assertThat(evaluator.get("fallback").get("cap_usd").decimalValue()).isEqualByComparingTo("5");
    assertThat(evaluator.get("fallback").get("cap_period").asText()).isEqualTo("MONTH");
    assertThat(evaluator.get("fallback").get("remaining_usd").decimalValue()).isEqualByComparingTo("3");
    assertThat(item(panel(UUID.randomUUID(), course), "TUTOR").get("effective_status").asText())
        .as("otra función no se ve afectada").isNotEqualTo("UNAVAILABLE");
  }

  @Test
  void aScheduledChangeIsShownAndDoesNotApplyYet() throws Exception {
    UUID course = course();
    Instant at = Instant.now().plus(7, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MILLIS);
    policies.schedulePending(TestOrganization.ID, ModelFunction.EVALUATOR,
        new PendingModeChange(FunctionMode.TEACHER_KEY_ONLY, at, ADMIN, Instant.now()), 0);

    var evaluator = item(panel(UUID.randomUUID(), course), "EVALUATOR");

    assertThat(evaluator.get("effective_mode").asText()).isEqualTo("ORGANIZATION");
    assertThat(evaluator.get("effective_status").asText()).isEqualTo("AVAILABLE");
    assertThat(evaluator.get("pending_change").get("mode").asText()).isEqualTo("TEACHER_KEY_ONLY");
    assertThat(Instant.parse(evaluator.get("pending_change").get("effective_at").asText())).isEqualTo(at);
  }

  @Test
  void aTeacherSeesOnlyTheirOwnActivationWithItsCapAndTerms() throws Exception {
    UUID course = course();
    UUID ana = UUID.randomUUID();
    UUID beto = UUID.randomUUID();
    String model = personalModel(ana);
    call(ana, put("/api/llm/courses/" + course + "/personal-keys/generator")
        .content("{\"model_deployment_id\":\"" + model + "\",\"accept_terms_version\":\"v2\"}"), 200);
    call(ana, put("/api/llm/courses/" + course + "/personal-keys/tutor")
        .content("{\"model_deployment_id\":\"" + model + "\",\"accept_terms_version\":\"v2\"}"), 200);
    call(ana, put("/api/llm/courses/" + course + "/personal-keys/code_agent")
        .content("{\"model_deployment_id\":\"" + model + "\",\"accept_terms_version\":\"v2\"}"), 200);
    jdbc.update("update llm.personal_key_course_activation set student_cap_usd=1.5, student_cap_period='WEEK',"
        + " terms_version='2026-11', terms_accepted_at=now() where owner_user_id=? and function='generator'", ana);

    var mine = panel(ana, course);
    var generator = item(mine, "GENERATOR").get("activation");
    assertThat(generator.get("enabled").asBoolean()).isTrue();
    assertThat(generator.get("status").asText()).isEqualTo("ACTIVE");
    assertThat(generator.get("student_cap_usd").decimalValue()).isEqualByComparingTo("1.5");
    assertThat(generator.get("student_cap_period").asText()).isEqualTo("WEEK");
    assertThat(generator.get("terms_version").asText()).isEqualTo("2026-11");
    assertThat(generator.has("accepted_at")).isTrue();
    assertThat(item(mine, "TUTOR").get("activation").get("status").asText()).isEqualTo("ACTIVE");
    assertThat(item(mine, "CODE_AGENT").get("activation").get("status").asText()).isEqualTo("ACTIVE");
    assertThat(item(mine, "GENERATOR").get("effective_status").asText()).isEqualTo("AVAILABLE");

    // Otro docente del curso no ve la activación ajena, ni la propia del curso (el tutor) que no es suya.
    var theirs = panel(beto, course);
    assertThat(item(theirs, "GENERATOR").has("activation")).isFalse();
    assertThat(item(theirs, "TUTOR").has("activation")).isFalse();
    assertThat(theirs.toString()).doesNotContain(model).doesNotContain("terms_version");
  }

  @Test
  void aCourseOfAnotherOrganizationIsNotVisible() throws Exception {
    UUID course = course();
    UUID otherOrganization = UUID.randomUUID();

    var response = mvc.perform(asHumanAdminOf(otherOrganization, get("/api/llm/courses/" + course + "/ai-functions")))
        .andReturn().getResponse();

    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(404);
    assertThat(response.getContentAsString()).doesNotContain("EVALUATOR");
  }

  @Test
  void aTeacherWhoDoesNotTeachTheCourseIsRejected() throws Exception {
    UUID course = UUID.randomUUID();
    ownCourse(course);

    call(UUID.randomUUID(), get("/api/llm/courses/" + course + "/ai-functions"), 403);
  }
}
