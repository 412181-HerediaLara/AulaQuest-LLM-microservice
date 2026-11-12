package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.LocalSecret;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.NewCredential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.NewKey;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** Política del curso para la key del alumno, el estado de las keys de sus alumnos y el modo que
 * lee Practical, de punta a punta contra Postgres. */
@Transactional
class CourseStudentKeyPolicyIT extends AbstractIntegrationIT {
  @Autowired private StudentAssistantKeyPort keys;

  private final UUID professor = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final UUID otherOrganization = UUID.randomUUID();
  private UUID geminiDeployment;
  private UUID openAiDeployment;
  private UUID groqDeployment;
  private UUID foreignOrganizationDeployment;
  private UUID otherCourseDeployment;

  @BeforeEach
  void seed() {
    ownCourse(course);
    geminiDeployment = deployment("gemini", "{}", "GLOBAL", null, TestOrganization.ID, "gemini-2.5-flash");
    openAiDeployment = deployment("openai-compatible", "{\"baseUrl\":\"https://api.openai.com/v1\"}", "GLOBAL", null,
        TestOrganization.ID, "gpt-4.1-mini");
    groqDeployment = deployment("openai-compatible", "{\"baseUrl\":\"https://api.groq.com/openai/v1\"}", "GLOBAL",
        null, TestOrganization.ID, "llama-3");
    foreignOrganizationDeployment = deployment("gemini", "{}", "GLOBAL", null, otherOrganization, "gemini-other-org");
    otherCourseDeployment = deployment("gemini", "{}", "COURSE", UUID.randomUUID(), TestOrganization.ID,
        "gemini-other-course");
  }

  private UUID deployment(String providerKey, String config, String scope, UUID cohort, UUID organization,
      String model) {
    UUID credential = UUID.randomUUID();
    if (cohort != null) {
      jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
          + " on conflict (course_id) do nothing", cohort, organization);
    }
    jdbc.update("insert into llm.provider_credentials (id, provider_key, display_name, public_configuration,"
        + " secret_mask, created_by_user_id, state, scope, secret_source, secret_ref, secret_version,"
        + " course_cohort_id, organization_id) values (?, ?, ?, ?::jsonb, 'x', ?, 'ACTIVE',"
        + " ?::llm.provider_credential_scope, 'VAULT', ?, 1, ?, ?)",
        credential, providerKey, "Sistema " + credential, config, TEACHER, scope, "tpi/it/" + credential, cohort,
        organization);
    UUID deployment = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
        + " model_version, capabilities, evaluator_state) values (?, ?, ?, '1', ?, 'v1', '{}'::jsonb, 'CANDIDATE')",
        deployment, credential, providerKey, model);
    return deployment;
  }

  private MockHttpServletRequestBuilder professor(String role, UUID target, MockHttpServletRequestBuilder request) {
    IntegrationIdentityStubState.reset();
    CURSOS_DEL_DOCENTE.add(target);
    if ("PROFESSOR_READ_ONLY".equals(role)) {
      CURSOS_SOLO_LECTURA.add(target);
    } else {
      CURSOS_CON_PROFESSOR.add(target);
    }
    return GatewayHeaders.humanAs(professor, role).apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON);
  }

  private JsonNode asProfessor(MockHttpServletRequestBuilder request, int status) throws Exception {
    return call(professor("PROFESSOR", course, request), status);
  }

  private JsonNode call(MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(request).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    String content = response.getContentAsString();
    return content.isEmpty() ? json.nullNode() : json.readTree(content);
  }

  private String policyUri() {
    return "/api/llm/courses/" + course + "/student-key-policy";
  }

  private static String pin(String mode, String... pairs) {
    String models = IntStream.range(0, pairs.length / 2)
        .mapToObj(i -> "{\"provider\":\"" + pairs[2 * i] + "\",\"deployment_id\":\"" + pairs[2 * i + 1] + "\"}")
        .collect(Collectors.joining(","));
    return "{\"practice_mode\":\"" + mode + "\",\"models\":[" + models + "]}";
  }

  private static List<String> values(JsonNode items, String field) {
    List<String> values = new ArrayList<>();
    items.forEach(item -> values.add(item.path(field).asText()));
    return values;
  }

  @Test
  void aCourseWithoutPolicyIsSystemOnlyAndOffersTheSystemModelsOfAdmittedProviders() throws Exception {
    JsonNode policy = asProfessor(get(policyUri()), 200);

    assertThat(policy.get("course_id").asText()).isEqualTo(course.toString());
    assertThat(policy.get("configured").asBoolean()).isFalse();
    assertThat(policy.get("practice_mode").asText()).isEqualTo("SYSTEM_ONLY");
    assertThat(policy.get("assessment_mode").asText()).isEqualTo("SYSTEM_ONLY");
    assertThat(policy.get("models")).isEmpty();
    assertThat(policy.get("admitted_providers")).extracting(JsonNode::asText).containsExactly("openai", "gemini");
    assertThat(values(policy.get("available_models"), "deployment_id"))
        .containsExactlyInAnyOrder(geminiDeployment.toString(), openAiDeployment.toString())
        .doesNotContain(groqDeployment.toString(), foreignOrganizationDeployment.toString(),
            otherCourseDeployment.toString());
    assertThat(policy.get("available_models").get(0).get("display_name").asText()).isNotBlank();
  }

  @Test
  void thePolicyRoundTripsIndexedByTheCohortAndKeepsTheOrderOfTheModels() throws Exception {
    JsonNode saved = asProfessor(put(policyUri()).content(
        pin("STUDENT_THEN_SYSTEM", "gemini", geminiDeployment.toString(), "openai", openAiDeployment.toString())),
        200);

    assertThat(saved.get("configured").asBoolean()).isTrue();
    assertThat(saved.get("practice_mode").asText()).isEqualTo("STUDENT_THEN_SYSTEM");
    assertThat(values(saved.get("models"), "provider")).containsExactly("gemini", "openai");
    assertThat(values(saved.get("models"), "model_id")).containsExactly("gemini-2.5-flash", "gpt-4.1-mini");
    assertThat(saved.get("updated_by").asText()).isEqualTo(professor.toString());
    assertThat(asProfessor(get(policyUri()), 200).get("practice_mode").asText()).isEqualTo("STUDENT_THEN_SYSTEM");
    assertThat(jdbc.queryForObject("select count(*) from llm.course_student_key_policy where course_cohort_id = ?"
        + " and organization_id = ?", Integer.class, course, TestOrganization.ID)).isEqualTo(1);

    JsonNode replaced = asProfessor(put(policyUri()).content(pin("STUDENT_ONLY", "openai", openAiDeployment.toString())),
        200);
    assertThat(values(replaced.get("models"), "provider")).containsExactly("openai");
    assertThat(jdbc.queryForObject("select count(*) from llm.course_student_key_model where course_cohort_id = ?",
        Integer.class, course)).isEqualTo(1);

    asProfessor(delete(policyUri()), 204);
    assertThat(asProfessor(get(policyUri()), 200).get("configured").asBoolean()).isFalse();
    assertThat(jdbc.queryForObject("select count(*) from llm.course_student_key_model where course_cohort_id = ?",
        Integer.class, course)).isZero();
  }

  @Test
  void invalidPoliciesAreRejectedWithoutStoringAnything() throws Exception {
    List<String> invalid = List.of(
        pin("STUDENT_THEN_SYSTEM"),
        pin("STUDENT_ONLY"),
        pin("MAYBE", "gemini", geminiDeployment.toString()),
        pin("STUDENT_ONLY", "gemini", geminiDeployment.toString(), "gemini", geminiDeployment.toString()),
        pin("STUDENT_ONLY", "anthropic", geminiDeployment.toString()),
        pin("STUDENT_ONLY", "gemini", UUID.randomUUID().toString()),
        pin("STUDENT_ONLY", "openai", geminiDeployment.toString()),
        pin("STUDENT_ONLY", "openai", groqDeployment.toString()),
        pin("STUDENT_ONLY", "gemini", foreignOrganizationDeployment.toString()),
        pin("STUDENT_ONLY", "gemini", otherCourseDeployment.toString()),
        "{\"practice_mode\":\"SYSTEM_ONLY\",\"assessment_mode\":\"STUDENT_ONLY\",\"models\":[]}");

    for (String attempt : invalid) {
      JsonNode problem = asProfessor(put(policyUri()).content(attempt), 422);
      assertThat(problem.get("code").asText()).isEqualTo("VALIDATION_ERROR");
    }
    assertThat(jdbc.queryForObject("select count(*) from llm.course_student_key_policy where course_cohort_id = ?",
        Integer.class, course)).isZero();
  }

  @Test
  void aSystemOnlyPolicyNeedsNoModelsAndAcceptsAnExplicitSystemAssessment() throws Exception {
    JsonNode saved = asProfessor(put(policyUri()).content(
        "{\"practice_mode\":\"SYSTEM_ONLY\",\"assessment_mode\":\"SYSTEM_ONLY\",\"models\":[]}"), 200);

    assertThat(saved.get("configured").asBoolean()).isTrue();
    assertThat(saved.get("practice_mode").asText()).isEqualTo("SYSTEM_ONLY");
  }

  @Test
  void aReadOnlyProfessorNeitherReadsNorChangesThePolicy() throws Exception {
    call(professor("PROFESSOR_READ_ONLY", course, get(policyUri())), 403);
    call(professor("PROFESSOR_READ_ONLY", course, put(policyUri()).content(pin("SYSTEM_ONLY"))), 403);
    call(professor("PROFESSOR_READ_ONLY", course, delete(policyUri())), 403);
    call(GatewayHeaders.humanAs(professor, "STUDENT").apply(get(policyUri()))
        .header("X-Organization-Id", TestOrganization.ID.toString()), 403);
    assertThat(jdbc.queryForObject("select count(*) from llm.course_student_key_policy where course_cohort_id = ?",
        Integer.class, course)).isZero();
  }

  @Test
  void theStudentKeyReportCountsConfiguredFailingAndMissingStudents() throws Exception {
    UUID configured = student("openai", StudentAssistantKeyPort.ACTIVE);
    UUID failing = student("gemini", StudentAssistantKeyPort.FAILING);
    UUID missing = UUID.randomUUID();
    UUID foreign = foreignOrganizationStudent();
    String ids = String.join(",", configured.toString(), failing.toString(), missing.toString(), foreign.toString());

    JsonNode anyProvider = asProfessor(get("/api/llm/courses/" + course + "/student-keys?student_ids=" + ids), 200);

    assertThat(anyProvider.get("total").asInt()).isEqualTo(4);
    assertThat(anyProvider.get("without_key").asInt()).isEqualTo(2);
    assertThat(anyProvider.get("failing").asInt()).isEqualTo(1);
    assertThat(statusOf(anyProvider, configured)).isEqualTo("CONFIGURED");
    assertThat(statusOf(anyProvider, failing)).isEqualTo("FAILING");
    assertThat(statusOf(anyProvider, missing)).isEqualTo("MISSING");
    assertThat(statusOf(anyProvider, foreign)).isEqualTo("MISSING");
    assertThat(anyProvider.get("students").get(0).get("providers").get(0).asText()).isEqualTo("openai");

    asProfessor(put(policyUri()).content(pin("STUDENT_ONLY", "gemini", geminiDeployment.toString())), 200);
    JsonNode pinned = asProfessor(get("/api/llm/courses/" + course + "/student-keys?student_ids=" + ids), 200);

    assertThat(pinned.get("practice_mode").asText()).isEqualTo("STUDENT_ONLY");
    assertThat(statusOf(pinned, configured)).isEqualTo("MISSING");
    assertThat(statusOf(pinned, failing)).isEqualTo("FAILING");
    assertThat(pinned.toString()).doesNotContain("masked").doesNotContain("api_key");
  }

  @Test
  void theStudentKeyReportAcceptsAtMost500StudentsAndValidIds() throws Exception {
    String many = IntStream.range(0, 501).mapToObj(i -> UUID.randomUUID().toString()).collect(Collectors.joining(","));
    String exact = IntStream.range(0, 500).mapToObj(i -> UUID.randomUUID().toString()).collect(Collectors.joining(","));

    asProfessor(get("/api/llm/courses/" + course + "/student-keys?student_ids=" + many), 422);
    assertThat(asProfessor(get("/api/llm/courses/" + course + "/student-keys?student_ids=" + exact), 200)
        .get("total").asInt()).isEqualTo(500);
    asProfessor(get("/api/llm/courses/" + course + "/student-keys?student_ids=not-a-uuid"), 422);
    assertThat(asProfessor(get("/api/llm/courses/" + course + "/student-keys"), 200).get("total").asInt()).isZero();
  }

  @Test
  void practicalReadsTheModeAndAPersonCannot() throws Exception {
    JsonNode defaults = call(service(get("/api/llm/assistant/student-key-mode?course_id=" + course)), 200);
    assertThat(defaults.get("course_id").asText()).isEqualTo(course.toString());
    assertThat(defaults.get("practice_mode").asText()).isEqualTo("SYSTEM_ONLY");

    asProfessor(put(policyUri()).content(pin("STUDENT_THEN_SYSTEM", "gemini", geminiDeployment.toString())), 200);
    assertThat(call(service(get("/api/llm/assistant/student-key-mode?course_id=" + course)), 200)
        .get("practice_mode").asText()).isEqualTo("STUDENT_THEN_SYSTEM");

    call(GatewayHeaders.humanAs(UUID.randomUUID(), "STUDENT").apply(get(
        "/api/llm/assistant/student-key-mode?course_id=" + course))
        .header("X-Organization-Id", TestOrganization.ID.toString()), 403);
  }

  private MockHttpServletRequestBuilder service(MockHttpServletRequestBuilder request) {
    return request.header("X-Principal-Type", "service").header("X-Service-Id", "practical-challenge-service")
        .header("X-Service-Scopes", "MS,llm.assistant.step")
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON);
  }

  private static String statusOf(JsonNode report, UUID student) {
    for (JsonNode item : report.get("students")) {
      if (student.toString().equals(item.get("student_id").asText())) {
        return item.get("status").asText();
      }
    }
    throw new AssertionError("student missing from the report");
  }

  private UUID student(String provider, String status) {
    UUID student = UUID.randomUUID();
    insertKey(TestOrganization.ID, student, provider, status);
    return student;
  }

  private UUID foreignOrganizationStudent() {
    UUID student = UUID.randomUUID();
    insertKey(otherOrganization, student, "openai", StudentAssistantKeyPort.ACTIVE);
    return student;
  }

  private void insertKey(UUID organization, UUID student, String provider, String status) {
    var encrypted = crypto.encrypt("{}");
    UUID credential = UUID.randomUUID();
    keys.insert(new NewKey(UUID.randomUUID(), organization, student, provider, new NewCredential(credential,
        "gemini".equals(provider) ? "gemini" : "openai-compatible", "Asistente", Map.of(),
        new LocalSecret(encrypted.value(), encrypted.nonce()), "mask"), "byok-v1", Instant.now()));
    if (StudentAssistantKeyPort.FAILING.equals(status)) {
      keys.markFailing(credential, "STUDENT_KEY_INVALID", Instant.now());
    }
  }
}
