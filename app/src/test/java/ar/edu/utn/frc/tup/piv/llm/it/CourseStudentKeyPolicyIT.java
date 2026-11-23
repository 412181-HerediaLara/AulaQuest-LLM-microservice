package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.LocalSecret;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.NewCredential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.NewKey;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting.ChoiceRequest;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCatalog;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeySettingsService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** Política del curso para la key del alumno, el estado de las keys de sus alumnos y el modo que
 * lee Practical, de punta a punta contra Postgres. */
@Transactional
@TestPropertySource(properties = "llm.student-keys.admitted-providers=openai,gemini")
class CourseStudentKeyPolicyIT extends AbstractIntegrationIT {
  @Autowired private StudentAssistantKeyPort keys;
  @Autowired private CourseStudentKeyPolicyPort policies;
  @Autowired private StudentKeyRouting routing;
  @Autowired private StudentKeyCatalog catalog;
  @Autowired private StudentKeySettingsService settings;
  @MockitoBean private CourseRosterPort roster;

  private final Map<UUID, String> padron = new HashMap<>();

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
    padron.clear();
    when(roster.rolesOf(any(), any())).thenAnswer(call -> new HashMap<>(padron));
    geminiDeployment = deployment("gemini", "{}", "GLOBAL", null, TestOrganization.ID, "gemini-2.5-flash");
    openAiDeployment = deployment("openai-compatible", "{\"baseUrl\":\"https://api.openai.com/v1\"}", "GLOBAL", null,
        TestOrganization.ID, "gpt-4.1-mini");
    // Modelo de una credencial de la organización: no es BYOK, no se ofrece ni se puede fijar.
    groqDeployment = ByokCatalogSeed.credentialModel(jdbc, TEACHER, TestOrganization.ID, "openai-compatible",
        "{\"baseUrl\":\"https://api.groq.com/openai/v1\"}", "llama-3");
    foreignOrganizationDeployment = deployment("gemini", "{}", "GLOBAL", null, otherOrganization, "gemini-other-org");
    otherCourseDeployment = deployment("gemini", "{}", "COURSE", UUID.randomUUID(), TestOrganization.ID,
        "gemini-other-course");
    enable(geminiDeployment, false, true);
    enable(openAiDeployment, false, true);
    enable(groqDeployment, false, true);
    enable(foreignOrganizationDeployment, false, true);
    enable(otherCourseDeployment, false, true);
    ByokCatalogSeed.enableStudentKeys(jdbc, TestOrganization.ID);
  }

  private void enable(UUID deployment, boolean tutor, boolean codeAgent) {
    jdbc.update("delete from llm.byok_enabled_model where organization_id = ? and deployment_id = ?",
        TestOrganization.ID, deployment);
    if (!codeAgent) {
      return;
    }
    jdbc.update("insert into llm.byok_enabled_model (organization_id, deployment_id, tutor_enabled,"
        + " code_agent_enabled, updated_by, updated_at, accepted_for_assisted_levels, accepted_by,"
        + " accepted_at) values (?, ?, false, true, ?, now(), true, ?, now())", TestOrganization.ID,
        deployment, TEACHER, TEACHER);
  }

  private static String pinFunction(String mode, String provider, String function, UUID deployment) {
    return "{\"practice_mode\":\"" + mode + "\",\"models\":[{\"provider\":\"" + provider + "\","
        + (function == null ? "" : "\"function\":\"" + function + "\",") + "\"deployment_id\":\"" + deployment
        + "\"}]}";
  }

  private UUID deployment(String providerKey, String config, String scope, UUID cohort, UUID organization,
      String model) {
    if (cohort != null) {
      jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
          + " on conflict (course_id) do nothing", cohort, organization);
    }
    // Catálogo BYOK: las credenciales de la organización ya no son modelos BYOK.
    UUID deployment = ByokCatalogSeed.catalogModel(jdbc, TEACHER, organization, cohort, providerKey, config, model);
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
    assertThat(policy.get("available_models")).hasSize(2);
    assertThat(values(policy.get("available_models"), "function")).containsExactlyInAnyOrder("code_agent",
        "code_agent");
    assertThat(values(policy.get("available_models"), "deployment_id"))
        .containsExactlyInAnyOrder(geminiDeployment.toString(), openAiDeployment.toString())
        .doesNotContain(groqDeployment.toString(), foreignOrganizationDeployment.toString(),
            otherCourseDeployment.toString());
    assertThat(policy.get("available_models").get(0).get("display_name").asText()).isNotBlank();
  }

  @Test
  void theModelsOfTheOrganizationCredentialsAreNeverAvailableNorPinnable() throws Exception {
    UUID credentialOpenAi = ByokCatalogSeed.credentialModel(jdbc, TEACHER, TestOrganization.ID, "openai-compatible",
        "{\"baseUrl\":\"https://api.openai.com/v1\"}", "gpt-from-credential");
    enable(credentialOpenAi, false, true);

    JsonNode policy = asProfessor(get(policyUri()), 200);

    assertThat(values(policy.get("available_models"), "deployment_id")).doesNotContain(credentialOpenAi.toString());
    JsonNode problem = asProfessor(put(policyUri()).content(
        pin("STUDENT_ONLY", "openai", credentialOpenAi.toString())), 422);
    assertThat(problem.get("code").asText()).isEqualTo("VALIDATION_ERROR");
    assertThat(policies.find(TestOrganization.ID, course)).isEmpty();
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
  void onlyWhatTheAdminEnabledForCodeAgentIsOfferedAndPinned() throws Exception {
    enable(geminiDeployment, false, true);
    enable(openAiDeployment, false, true);
    UUID unmarkedGemini = deployment("gemini", "{}", "GLOBAL", null, TestOrganization.ID, "gemini-unmarked");

    JsonNode policy = asProfessor(get(policyUri()), 200);
    assertThat(policy.get("available_models")).hasSize(2);
    assertThat(policy.get("available_models").findValuesAsText("function")).containsOnly("code_agent");
    assertThat(values(policy.get("available_models"), "deployment_id"))
        .containsExactlyInAnyOrder(geminiDeployment.toString(), openAiDeployment.toString())
        .doesNotContain(unmarkedGemini.toString());
    assertThat(policy.get("admitted_providers")).extracting(JsonNode::asText).contains("openai", "gemini");

    JsonNode problem = asProfessor(put(policyUri()).content(
        pinFunction("STUDENT_ONLY", "gemini", "code_agent", unmarkedGemini)), 422);
    assertThat(problem.toString()).contains("BYOK_MODEL_NOT_ENABLED");
    asProfessor(put(policyUri()).content(pinFunction("STUDENT_ONLY", "openai", "code_agent", openAiDeployment)), 200);
    // Sin ningún modelo habilitado el proveedor deja de estar admitido en la organización.
    jdbc.update("delete from llm.byok_enabled_model where organization_id = ?", TestOrganization.ID);
    // Lo ya guardado se conserva (valid:false); un proveedor nuevo no admitido sigue rechazado.
    assertThat(asProfessor(put(policyUri()).content(pinFunction("STUDENT_ONLY", "openai", null, openAiDeployment)),
        200).get("models").get(0).get("valid").asBoolean()).isFalse();
    assertThat(asProfessor(put(policyUri()).content(pinFunction("STUDENT_ONLY", "gemini", null, geminiDeployment)),
        422).toString()).contains("VALIDATION_ERROR");
  }

  @Test
  void aProviderOutsideTheCatalogCannotBePinned() throws Exception {
    JsonNode problem = asProfessor(put(policyUri()).content(
        pinFunction("STUDENT_ONLY", "anthropic", "code_agent", groqDeployment)), 422);
    assertThat(problem.get("code").asText()).isEqualTo("VALIDATION_ERROR");
    assertThat(problem.toString()).doesNotContain("BYOK_MODEL_NOT_ENABLED");
    asProfessor(put(policyUri()).content(pinFunction("STUDENT_ONLY", "openai", "code_agent", groqDeployment)), 422);
    asProfessor(put(policyUri()).content(pinFunction("STUDENT_ONLY", "gemini", "moderator", geminiDeployment)),
        422);
  }

  @Test
  void aModelIsPinnedPerProviderAndAbsentFunctionMeansCodeAgent() throws Exception {
    String both = "{\"practice_mode\":\"STUDENT_THEN_SYSTEM\",\"models\":["
        + "{\"provider\":\"gemini\",\"deployment_id\":\"" + geminiDeployment + "\"},"
        + "{\"provider\":\"openai\",\"function\":\"code_agent\",\"deployment_id\":\"" + openAiDeployment
        + "\"}]}";

    JsonNode saved = asProfessor(put(policyUri()).content(both), 200);

    assertThat(values(saved.get("models"), "function")).containsExactly("code_agent", "code_agent");
    assertThat(saved.get("models")).allSatisfy(model -> assertThat(model.get("valid").asBoolean()).isTrue());
    assertThat(policies.find(TestOrganization.ID, course).orElseThrow().models()).hasSize(2);
    assertThat(policies.find(TestOrganization.ID, course).orElseThrow().pins()).hasSize(2);

    String repeated = "{\"practice_mode\":\"STUDENT_ONLY\",\"models\":["
        + "{\"provider\":\"gemini\",\"function\":\"code_agent\",\"deployment_id\":\"" + geminiDeployment + "\"},"
        + "{\"provider\":\"gemini\",\"function\":\"code_agent\",\"deployment_id\":\"" + geminiDeployment + "\"}]}";
    asProfessor(put(policyUri()).content(repeated), 422);
    assertThat(policies.find(TestOrganization.ID, course).orElseThrow().pins()).hasSize(2);
  }

  @Test
  void aPinnedModelThatIsNoLongerEnabledIsReportedInvalidAndIsKeptWhenSavedAgain() throws Exception {
    asProfessor(put(policyUri()).content(pinFunction("STUDENT_ONLY", "gemini", "code_agent", geminiDeployment)), 200);
    enable(geminiDeployment, false, false);
    // Gemini sigue admitido por otro modelo marcado del catálogo de la organización.
    enable(deployment("gemini", "{}", "GLOBAL", null, TestOrganization.ID, "gemini-still-enabled"), false, true);

    JsonNode policy = asProfessor(get(policyUri()), 200);

    assertThat(policy.get("models")).hasSize(1);
    assertThat(policy.get("models").get(0).get("valid").asBoolean()).isFalse();
    JsonNode kept = asProfessor(put(policyUri()).content(
        pinFunction("STUDENT_ONLY", "gemini", "code_agent", geminiDeployment)), 200);
    assertThat(kept.get("models")).hasSize(1);
    assertThat(kept.get("models").get(0).get("valid").asBoolean()).isFalse();
    assertThat(policies.find(TestOrganization.ID, course).orElseThrow().pins()).hasSize(1);
    // Un modelo nuevo sin marca sigue rechazado, y no cambia lo guardado.
    UUID unmarked = deployment("gemini", "{}", "GLOBAL", null, TestOrganization.ID, "gemini-unmarked");
    assertThat(asProfessor(put(policyUri()).content(
        pinFunction("STUDENT_ONLY", "gemini", "code_agent", unmarked)), 422).toString())
        .contains("BYOK_MODEL_NOT_ENABLED");
    assertThat(policies.find(TestOrganization.ID, course).orElseThrow().pins()).hasSize(1);
  }

  @Test
  void theProductionCaseKeepsTheModelsTheAdminUnmarkedAndMarksOnlyWhatIsStillEnabled() throws Exception {
    asProfessor(put(policyUri()).content(pin("STUDENT_THEN_SYSTEM", "gemini", geminiDeployment.toString(),
        "openai", openAiDeployment.toString())), 200);
    enable(geminiDeployment, false, false);

    JsonNode saved = asProfessor(put(policyUri()).content(pin("STUDENT_THEN_SYSTEM", "gemini",
        geminiDeployment.toString(), "openai", openAiDeployment.toString())), 200);

    assertThat(values(saved.get("models"), "provider")).containsExactly("gemini", "openai");
    assertThat(saved.get("models").get(0).get("valid").asBoolean()).isFalse();
    assertThat(saved.get("models").get(1).get("valid").asBoolean()).isTrue();
    // Lo que el profesor no manda se borra: es su forma de quitarlo.
    JsonNode removed = asProfessor(put(policyUri()).content(pin("STUDENT_THEN_SYSTEM", "openai",
        openAiDeployment.toString())), 200);
    assertThat(values(removed.get("models"), "provider")).containsExactly("openai");
  }

  // T3.8: el fijado conservado sin marca nunca llega a la cadena del alumno.
  @Test
  void theChainNeverUsesAKeptPinTheAdminUnmarked() {
    UUID onlyUnmarked = UUID.randomUUID();
    UUID both = UUID.randomUUID();
    insertKey(TestOrganization.ID, onlyUnmarked, "gemini", StudentAssistantKeyPort.ACTIVE);
    insertKey(TestOrganization.ID, both, "gemini", StudentAssistantKeyPort.ACTIVE);
    insertKey(TestOrganization.ID, both, "openai", StudentAssistantKeyPort.ACTIVE);
    saveAsProfessor(pin("STUDENT_THEN_SYSTEM", "gemini", geminiDeployment.toString(), "openai",
        openAiDeployment.toString()));
    enable(geminiDeployment, false, false);
    saveAsProfessor(pin("STUDENT_THEN_SYSTEM", "gemini", geminiDeployment.toString(), "openai",
        openAiDeployment.toString()));

    var withBoth = routing.choose(chainRequest(both));
    assertThat(withBoth.student()).isTrue();
    assertThat(withBoth.provider()).isEqualTo("openai");
    assertThat(withBoth.deploymentId()).isEqualTo(openAiDeployment);
    assertThat(routing.choose(chainRequest(onlyUnmarked)).student()).isFalse();
  }

  private void saveAsProfessor(String body) {
    try {
      asProfessor(put(policyUri()).content(body), 200);
    } catch (Exception failure) {
      throw new AssertionError(failure);
    }
  }

  private ChoiceRequest chainRequest(UUID student) {
    return new ChoiceRequest(TestOrganization.ID, AiCallDomain.ASSISTANT, Assistance.ASSISTED, null, student,
        UUID.randomUUID(), course, StudentKeyRouting.PRACTICE, StudentKeyRouting.STUDENT_THEN_SYSTEM,
        "turn-" + UUID.randomUUID());
  }

  @Test
  void rowsFromBeforeTheMigrationAreCodeAgent() {
    UUID legacy = UUID.randomUUID();
    jdbc.update("insert into llm.course_student_key_policy (organization_id, course_cohort_id, practice_mode,"
        + " assessment_mode, updated_by, updated_at) values (?, ?, 'STUDENT_ONLY', 'SYSTEM_ONLY', ?, now())",
        TestOrganization.ID, legacy, TEACHER);
    jdbc.update("insert into llm.course_student_key_model (organization_id, course_cohort_id, provider, model_id,"
        + " deployment_id, position) values (?, ?, 'gemini', 'gemini-2.5-flash', ?, 0)", TestOrganization.ID, legacy,
        geminiDeployment);

    assertThat(jdbc.queryForObject("select function from llm.course_student_key_model where course_cohort_id = ?",
        String.class, legacy)).isEqualTo("code_agent");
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
  void thePolicyCarriesTheEffectiveStateOfTheThreeLevels() throws Exception {
    JsonNode effective = asProfessor(get(policyUri()), 200).get("effective");

    assertThat(effective).hasSize(3);
    assertThat(values(effective, "assistance")).containsExactly("SOCRATIC_TUTOR", "ASSISTED", "AGENT");
    assertThat(values(effective, "function")).containsExactly("tutor", "code_agent", "code_agent");
    assertThat(effective.get(0).get("available").asBoolean()).isTrue();
    assertThat(effective.get(0).get("reason").isNull()).isTrue();
    // La semilla base no asigna modelo al agente de código.
    assertThat(effective.get(1).get("available").asBoolean()).isFalse();
    assertThat(effective.get(1).get("reason").asText()).isEqualTo("NO_MODEL_ASSIGNED");
    assertThat(effective.get(2).get("reason").asText()).isEqualTo("NO_MODEL_ASSIGNED");
  }

  @Test
  void theEffectiveStateReportsADisabledFunctionAndAMissingModerator() throws Exception {
    mode("tutor", "OFF");
    mode("code_agent", "TEACHER_KEY_ONLY");
    JsonNode off = asProfessor(get(policyUri()), 200).get("effective");
    assertThat(off.get(0).get("reason").asText()).isEqualTo("FUNCTION_DISABLED");
    // Sin key del docente ni respaldo, el agente de código no figura disponible.
    assertThat(off.get(1).get("reason").asText()).isEqualTo("FUNCTION_TEACHER_KEY_ONLY");
    assertThat(off.get(2).get("available").asBoolean()).isFalse();

    jdbc.update("delete from llm.function_availability_policy");
    mode("moderator", "OFF");
    JsonNode noModerator = asProfessor(get(policyUri()), 200).get("effective");
    assertThat(noModerator.get(0).get("reason").asText()).isEqualTo("MODERATOR_UNAVAILABLE");
    assertThat(noModerator.get(0).get("available").asBoolean()).isFalse();
  }

  private void mode(String function, String mode) {
    jdbc.update("insert into llm.function_availability_policy (organization_id, function, mode, updated_by, updated_at)"
        + " values (?, ?, ?, ?, now())"
        + " on conflict (organization_id, function) do update set mode = excluded.mode", TestOrganization.ID, function, mode, TEACHER);
  }

  @Test
  void theStudentKeyReportCountsConfiguredFailingAndMissingStudents() throws Exception {
    UUID configured = student("openai", StudentAssistantKeyPort.ACTIVE);
    UUID failing = student("gemini", StudentAssistantKeyPort.FAILING);
    UUID missing = UUID.randomUUID();
    UUID foreign = foreignOrganizationStudent();
    padron.put(missing, "STUDENT");
    padron.put(foreign, "STUDENT");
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
    UUID rostered = UUID.randomUUID();
    padron.put(rostered, "STUDENT");

    asProfessor(get("/api/llm/courses/" + course + "/student-keys?student_ids=" + many), 422);
    assertThat(asProfessor(get("/api/llm/courses/" + course + "/student-keys?student_ids=" + exact), 200)
        .get("total").asInt()).isZero();
    asProfessor(get("/api/llm/courses/" + course + "/student-keys?student_ids=not-a-uuid"), 422);
    assertThat(asProfessor(get("/api/llm/courses/" + course + "/student-keys"), 200).get("total").asInt()).isOne();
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
    padron.put(student, "STUDENT");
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

  private Object originalAllowlist;
  private UUID openCodeDeployment;
  private UUID codexDeployment;

  @AfterEach
  void restoreAllowlist() {
    if (originalAllowlist != null) {
      Object target = AopTestUtils.getUltimateTargetObject(catalog);
      ReflectionTestUtils.setField(target, "allowlist", originalAllowlist);
    }
  }

  // La lista permitida es una propiedad fija del contexto compartido: se amplía solo en estos tests y se restaura.
  private void admitGroqOpenCodeAndCodex() {
    Object target = AopTestUtils.getUltimateTargetObject(catalog);
    originalAllowlist = ReflectionTestUtils.getField(target, "allowlist");
    ReflectionTestUtils.setField(target, "allowlist",
        java.util.Set.of("openai", "gemini", "api-groq-com", "opencode-ai", "chatgpt-codex"));
    groqDeployment = deployment("openai-compatible", "{\"baseUrl\":\"https://api.groq.com/openai/v1\"}", "GLOBAL",
        null, TestOrganization.ID, "llama-3");
    enable(groqDeployment, false, true);
    openCodeDeployment = deployment("openai-compatible", "{\"baseUrl\":\"https://opencode.ai/zen/v1\"}", "GLOBAL",
        null, TestOrganization.ID, "opencode-model");
    enable(openCodeDeployment, false, true);
    codexDeployment = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, provider_key, adapter_version, model_id, model_version,"
        + " capabilities, evaluator_state, organization_id) values (?, 'chatgpt-codex', '1', 'gpt-5-codex', 'v1',"
        + " '{}'::jsonb, 'CANDIDATE', ?)", codexDeployment, TestOrganization.ID);
    enable(codexDeployment, false, true);
  }

  private String threePins() {
    return pin("STUDENT_THEN_SYSTEM", "api-groq-com", groqDeployment.toString(), "opencode-ai",
        openCodeDeployment.toString(), "chatgpt-codex", codexDeployment.toString());
  }

  // T3.7: el admin deja marcado solo Codex y el profesor reenvía Groq, OpenCode y Codex.
  @Test
  void theAdminLeavingOnlyCodexMarkedKeepsGroqAndOpenCodeInvalidAndCodexValid() throws Exception {
    admitGroqOpenCodeAndCodex();
    asProfessor(put(policyUri()).content(threePins()), 200);
    enable(groqDeployment, false, false);
    enable(openCodeDeployment, false, false);

    JsonNode saved = asProfessor(put(policyUri()).content(threePins()), 200);

    assertThat(values(saved.get("models"), "provider")).containsExactly("api-groq-com", "opencode-ai",
        "chatgpt-codex");
    assertThat(values(saved.get("models"), "valid")).containsExactly("false", "false", "true");
  }

  // T3.6: el fijado de Groq se conserva con valid=false si deja de estar disponible por cualquier causa.
  private void assertGroqKeptInvalid(Runnable breakIt) throws Exception {
    admitGroqOpenCodeAndCodex();
    asProfessor(put(policyUri()).content(pin("STUDENT_ONLY", "api-groq-com", groqDeployment.toString())), 200);
    breakIt.run();

    JsonNode kept = asProfessor(put(policyUri()).content(pin("STUDENT_ONLY", "api-groq-com",
        groqDeployment.toString())), 200);

    assertThat(values(kept.get("models"), "provider")).containsExactly("api-groq-com");
    assertThat(values(kept.get("models"), "valid")).containsExactly("false");
    assertThat(policies.find(TestOrganization.ID, course).orElseThrow().pins()).hasSize(1);
  }

  @Test
  void aPinWhoseProviderTheOrganizationSwitchedOffIsKeptInvalid() throws Exception {
    assertGroqKeptInvalid(() -> settings.setProvider(TestOrganization.ID, "api-groq-com", false, TEACHER));
  }

  @Test
  void aPinWhoseDeploymentWasArchivedIsKeptInvalid() throws Exception {
    assertGroqKeptInvalid(() -> jdbc.update("update llm.model_deployments set candidate_archived_at = now(),"
        + " candidate_slot = null where id = ?", groqDeployment));
  }

  @Test
  void aPinWhoseCatalogProviderWasRemovedIsKeptInvalid() throws Exception {
    assertGroqKeptInvalid(() -> jdbc.update("update llm.byok_provider set removed_at = now() where id ="
        + " (select byok_provider_id from llm.model_deployments where id = ?)", groqDeployment));
  }
}
