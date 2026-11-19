package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting.ChoiceRequest;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.NextTurnSource;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

/** La vista del alumno de qué key usa cada uno de sus cursos (AC-75): solo cursos de la organización
 * donde es alumno activo, proveedores ofrecidos, niveles con su fuente o su razón, y el mismo
 * resultado que elige la cadena real para el mismo estado. */
@Transactional
@TestPropertySource(properties = "llm.student-keys.admitted-providers=openai,gemini")
class StudentKeyCourseViewIT extends AbstractIntegrationIT {
  private static final String ROUTE = "/api/llm/me/assistant-key/courses";
  private static final String THEN = "STUDENT_THEN_SYSTEM";
  private static final String ONLY = "STUDENT_ONLY";

  @Autowired private StudentAssistantKeyPort keys;
  @Autowired private StudentKeyRouting routing;
  @MockitoBean private CourseMembershipPort memberships;

  private final UUID student = UUID.randomUUID();
  private final UUID systemCredential = UUID.randomUUID();
  private final UUID systemDeployment = UUID.randomUUID();
  private final UUID openaiCredential = UUID.randomUUID();
  private final UUID geminiCredential = UUID.randomUUID();
  private final UUID openaiCode = UUID.randomUUID();
  private final UUID geminiCode = UUID.randomUUID();
  private final UUID openaiTutor = UUID.randomUUID();
  private UUID course;

  @BeforeEach
  void fixture() {
    var system = crypto.encrypt("{\"apiKey\":\"sk-system-0011223344556677\"}");
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state)"
        + " values (?,?,'openai-compatible',?,'{}'::jsonb,?,?,'sk-s...6677',?,'ACTIVE')", TestOrganization.ID,
        systemCredential, "Sistema " + systemCredential, system.value(), system.nonce(), TEACHER);
    // Desde #508 el proveedor de la key sale del despliegue que habilita el ADMIN (ByokProviderId):
    // openai es openai-compatible con la URL fija de OpenAI y gemini, su propio adaptador.
    credential(openaiCredential, "openai-compatible", "{\"baseUrl\":\"https://api.openai.com/v1\"}");
    credential(geminiCredential, "gemini", "{}");
    deployment(systemDeployment, systemCredential, "openai-compatible", "sys-model");
    deployment(openaiCode, openaiCredential, "openai-compatible", "openai-model");
    deployment(geminiCode, geminiCredential, "gemini", "gemini-model");
    deployment(openaiTutor, openaiCredential, "openai-compatible", "openai-tutor-model");
    enable(openaiCode, false, true);
    enable(geminiCode, false, true);
    enable(openaiTutor, true, false);
    course = course(THEN);
    pin(course, "openai", "code_agent", openaiCode, "openai-model");
    pin(course, "gemini", "code_agent", geminiCode, "gemini-model");
    pin(course, "openai", "tutor", openaiTutor, "openai-tutor-model");
    when(memberships.membership(any(), eq(student), any())).thenReturn(new Membership("STUDENT", "ACTIVE"));
  }

  @Test
  void eachLevelSaysWhichKeyItUsesAndWhichOnesItSkipsAndWhy() throws Exception {
    key("gemini", 1);
    key("openai", 2);

    JsonNode view = call(course.toString(), 200);

    assertThat(view.get("offered_providers")).extracting(JsonNode::asText).containsExactly("gemini", "openai");
    JsonNode only = view.get("courses").get(0);
    assertThat(only.get("course_id").asText()).isEqualTo(course.toString());
    assertThat(only.get("practice_mode").asText()).isEqualTo(THEN);
    assertThat(only.get("admitted_providers")).extracting(JsonNode::asText).containsExactly("gemini", "openai");
    assertThat(only.get("levels")).hasSize(3);
    JsonNode tutor = level(only, "SOCRATIC_TUTOR");
    assertThat(tutor.get("source").asText()).isEqualTo("STUDENT_BACKUP");
    assertThat(tutor.get("provider").asText()).isEqualTo("openai");
    assertThat(tutor.get("skipped_keys")).hasSize(1);
    assertThat(tutor.get("skipped_keys").get(0).get("provider").asText()).isEqualTo("gemini");
    assertThat(tutor.get("skipped_keys").get(0).get("reason").asText()).isEqualTo("no_model_for_function");
    assertThat(tutor.get("unavailable_reason").isNull()).isTrue();
    JsonNode ask = level(only, "ASSISTED");
    assertThat(ask.get("source").asText()).isEqualTo("STUDENT_PRIMARY");
    assertThat(ask.get("provider").asText()).isEqualTo("gemini");
    assertThat(ask.get("skipped_keys")).isEmpty();
  }

  @Test
  void aCourseWithoutPolicyOrWithTheSystemModeUsesNoKeyOfTheStudent() throws Exception {
    key("openai", 1);
    UUID noPolicy = ownCourse();
    UUID systemOnly = course("SYSTEM_ONLY");
    pin(systemOnly, "openai", "code_agent", openaiCode, "openai-model");

    JsonNode view = call(noPolicy + "," + systemOnly, 200);

    assertThat(view.get("offered_providers")).extracting(JsonNode::asText).containsExactly("openai");
    for (JsonNode item : view.get("courses")) {
      assertThat(item.get("practice_mode").asText()).isEqualTo("SYSTEM_ONLY");
      for (JsonNode level : item.get("levels")) {
        assertThat(level.get("source").asText()).isEqualTo("SYSTEM");
        assertThat(level.get("provider").isNull()).isTrue();
      }
    }
    assertThat(view.get("courses").get(0).get("admitted_providers")).isEmpty();
  }

  @Test
  void strictConfiguredModeFallsBackWhenNoLevelAdmitsStudentKeys() throws Exception {
    UUID strict = course(ONLY);
    for (String[] setting : List.of(new String[] {"tutor", "OFF"},
        new String[] {"code_agent", "OFF"})) {
      jdbc.update("insert into llm.function_availability_policy(organization_id,function,mode,updated_by,updated_at)"
          + " values (?,?,?,?,now()) on conflict (organization_id,function) do update set mode = excluded.mode",
          TestOrganization.ID, setting[0], setting[1], TEACHER);
    }
    JsonNode view = call(strict.toString(), 200).get("courses").get(0);
    var response = mvc.perform(get("/api/llm/assistant/student-key-mode").param("course_id", strict.toString())
        .header("X-Principal-Type", "service").header("X-Service-Id", "practical-challenge-service")
        .header("X-Service-Scopes", "MS,llm.assistant.step")
        .header("X-Organization-Id", TestOrganization.ID.toString())).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
    JsonNode mode = json.readTree(response.getContentAsString());
    for (JsonNode result : List.of(view, mode)) {
      assertThat(result.get("practice_mode").asText()).isEqualTo("SYSTEM_ONLY");
      assertThat(result.get("configured_practice_mode").asText()).isEqualTo(ONLY);
      for (JsonNode level : result.get("levels")) {
        assertThat(level.get("byok_applicable").asBoolean()).isFalse();
      }
    }
    assertThat(view.get("byok_available").asBoolean()).isFalse();
    assertThat(level(view, "SOCRATIC_TUTOR").get("unavailable_reason").asText()).isEqualTo("FUNCTION_DISABLED");
    assertThat(mode.get("levels").get(0).get("reason").asText()).isEqualTo("FUNCTION_DISABLED");
    assertThat(mode.get("levels").get(1).get("reason").asText()).isEqualTo("FUNCTION_DISABLED");
  }

  @Test
  void codeAgentUnderTeacherKeyOnlyIsAvailableOnlyWithTheStudentOwnKey() throws Exception {
    UUID strict = course(ONLY);
    pin(strict, "openai", "code_agent", openaiCode, "openai-model");
    jdbc.update("insert into llm.function_availability_policy(organization_id,function,mode,updated_by,updated_at,"
        + "fallback_to_org) values (?,'code_agent','TEACHER_KEY_ONLY',?,now(),false) on conflict"
        + " (organization_id,function) do update set mode = excluded.mode, fallback_to_org = false",
        TestOrganization.ID, TEACHER);

    JsonNode without = level(call(strict.toString(), 200).get("courses").get(0), "ASSISTED");
    assertThat(without.get("unavailable_reason").asText()).isEqualTo("FUNCTION_TEACHER_KEY_ONLY");

    key("openai", 1);
    JsonNode with = level(call(strict.toString(), 200).get("courses").get(0), "ASSISTED");
    assertThat(with.get("source").asText()).startsWith("STUDENT_");
    assertThat(with.get("unavailable_reason").isNull()).isTrue();
  }

  @Test
  void strictModeWithoutAUsableKeySaysNoneAndWhyItWasSkipped() throws Exception {
    UUID strict = course(ONLY);
    pin(strict, "openai", "code_agent", openaiCode, "openai-model");
    UUID credential = key("openai", 1);
    for (int i = 0; i < 20; i++) {
      keys.markFailing(credential, "STUDENT_KEY_INVALID", Instant.now());
    }

    JsonNode view = call(strict.toString(), 200);

    JsonNode ask = level(view.get("courses").get(0), "ASSISTED");
    assertThat(ask.get("source").asText()).isEqualTo("NONE");
    assertThat(ask.get("provider").isNull()).isTrue();
    assertThat(ask.get("skipped_keys").get(0).get("reason").asText()).isEqualTo("suspended");
    assertThat(ask.get("unavailable_reason").isNull()).isTrue();
  }

  @Test
  void aFunctionThatDoesNotAnswerSaysWhyAndReportsNoSource() throws Exception {
    key("openai", 1);
    jdbc.update("insert into llm.function_availability_policy(organization_id,function,mode,updated_by,updated_at)"
        + " values (?,'tutor','OFF',?,now())"
        + " on conflict (organization_id, function) do update set mode = excluded.mode", TestOrganization.ID, TEACHER);

    JsonNode view = call(course.toString(), 200);

    JsonNode tutor = level(view.get("courses").get(0), "SOCRATIC_TUTOR");
    assertThat(tutor.get("unavailable_reason").asText()).isEqualTo("FUNCTION_DISABLED");
    assertThat(tutor.get("source").asText()).isEqualTo("NONE");
    assertThat(level(view.get("courses").get(0), "ASSISTED").get("unavailable_reason").isNull()).isTrue();
  }

  @Test
  void coursesOfAnotherOrganizationUnknownOnesAndNonStudentsAreOmittedWithoutError() throws Exception {
    key("openai", 1);
    UUID foreign = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", foreign,
        UUID.randomUUID());
    UUID unknown = UUID.randomUUID();
    UUID inactive = course(THEN);
    when(memberships.membership(eq(inactive), eq(student), any())).thenReturn(new Membership("STUDENT", "INACTIVE"));
    UUID teacherOf = course(THEN);
    when(memberships.membership(eq(teacherOf), eq(student), any())).thenReturn(new Membership("TEACHER", "ACTIVE"));

    JsonNode view = call(String.join(",", foreign.toString(), unknown.toString(), inactive.toString(),
        teacherOf.toString(), course.toString()), 200);

    assertThat(view.get("courses")).hasSize(1);
    assertThat(view.get("courses").get(0).get("course_id").asText()).isEqualTo(course.toString());
    verify(memberships, never()).membership(eq(foreign), any(), any());
    verify(memberships, never()).membership(eq(unknown), any(), any());
  }

  @Test
  void aKeyOfAProviderNoCourseAdmitsIsNotOfferedButStaysVisibleAndDeletable() throws Exception {
    key("gemini", 1);
    UUID onlyOpenai = course(THEN);
    pin(onlyOpenai, "openai", "code_agent", openaiCode, "openai-model");

    JsonNode view = call(onlyOpenai.toString(), 200);

    assertThat(view.get("offered_providers")).extracting(JsonNode::asText).containsExactly("openai");
    var overview = mvc.perform(GatewayHeaders.humanAs(student, "STUDENT")
        .apply(get("/api/llm/me/assistant-key")).header("X-Organization-Id", TestOrganization.ID.toString()))
        .andReturn().getResponse();
    assertThat(overview.getStatus()).isEqualTo(200);
    assertThat(json.readTree(overview.getContentAsString()).get("keys").get(0).get("provider").asText())
        .isEqualTo("gemini");
    var removed = mvc.perform(GatewayHeaders.humanAs(student, "STUDENT")
        .apply(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
            "/api/llm/me/assistant-key/gemini"))
        .header("X-Organization-Id", TestOrganization.ID.toString())).andReturn().getResponse();
    assertThat(removed.getStatus()).isEqualTo(204);
  }

  @Test
  void moreThanThirtyIdsOrANonUuidIdOrNoIdsAre422() throws Exception {
    List<String> many = java.util.stream.Stream.generate(() -> UUID.randomUUID().toString()).limit(31).toList();
    call(String.join(",", many), 422);
    call("not-a-uuid", 422);
    call(course + ",oops", 422);
    call("", 422);
    List<String> exactly = java.util.stream.Stream.generate(() -> UUID.randomUUID().toString()).limit(30).toList();
    call(String.join(",", exactly), 200);
  }

  @Test
  void whenCoursesFailsTheViewAnswers503() throws Exception {
    when(memberships.membership(eq(course), eq(student), any())).thenThrow(
        CatalogCodes.unavailable("Courses no está disponible", "courses", new IllegalStateException("down")));

    call(course.toString(), 503);
  }

  @Test
  void theViewMatchesWhatTheRealChainChoosesForTheSameState() throws Exception {
    UUID primary = key("gemini", 1);
    key("openai", 2);
    UUID strict = course(ONLY);
    pin(strict, "openai", "code_agent", openaiCode, "openai-model");
    pin(strict, "gemini", "code_agent", geminiCode, "gemini-model");
    pin(strict, "openai", "tutor", openaiTutor, "openai-tutor-model");
    for (UUID target : List.of(course, strict)) {
      assertThat(viewSources(target)).isEqualTo(chainSources(target));
    }

    // La primaria se suspende: la vista y la cadena pasan juntas a la de respaldo.
    for (int i = 0; i < 20; i++) {
      keys.markFailing(primary, "STUDENT_KEY_INVALID", Instant.now());
    }
    for (UUID target : List.of(course, strict)) {
      assertThat(viewSources(target)).isEqualTo(chainSources(target));
    }
    assertThat(viewSources(course)).containsExactly("STUDENT_BACKUP", "STUDENT_BACKUP", "STUDENT_BACKUP");

    // Sin ninguna key que sirva: el modo mixto cae al sistema y el estricto corta.
    jdbc.update("delete from llm.student_assistant_key where student_id = ?", student);
    seedFakeFunctionAssignment("tutor", "fake-tutor");
    seedFakeFunctionAssignment("code_agent", "fake-code");
    for (UUID target : List.of(course, strict)) {
      assertThat(viewSources(target)).isEqualTo(chainSources(target));
    }
    assertThat(viewSources(course)).containsExactly("SYSTEM", "SYSTEM", "SYSTEM");
    assertThat(viewSources(strict)).containsExactly("NONE", "NONE", "NONE");
  }

  // El resultado de la vista, nivel por nivel, tal como sale por HTTP.
  private List<String> viewSources(UUID target) throws Exception {
    JsonNode levels = call(target.toString(), 200).get("courses").get(0).get("levels");
    return java.util.stream.StreamSupport.stream(levels.spliterator(), false)
        .map(level -> level.get("source").asText()).toList();
  }

  // Lo que elige la cadena real para un turno nuevo del mismo estado.
  private List<String> chainSources(UUID target) {
    String mode = jdbc.queryForObject("select practice_mode from llm.course_student_key_policy"
        + " where course_cohort_id = ?", String.class, target);
    return java.util.Arrays.stream(Assistance.values()).map(level -> {
      try {
        var choice = routing.choose(new ChoiceRequest(TestOrganization.ID, AiCallDomain.ASSISTANT, level,
            level.modelFunction(), student, UUID.randomUUID(), target, StudentKeyRouting.PRACTICE, mode,
            "turn-" + UUID.randomUUID()));
        if (!choice.student()) {
          return NextTurnSource.SYSTEM.name();
        }
        return StudentKeyRouting.ROLE_BACKUP.equals(choice.role()) ? NextTurnSource.STUDENT_BACKUP.name()
            : NextTurnSource.STUDENT_PRIMARY.name();
      } catch (StudentKeyException none) {
        return NextTurnSource.NONE.name();
      }
    }).toList();
  }

  private JsonNode call(String courseIds, int status) throws Exception {
    var request = GatewayHeaders.humanAs(student, "STUDENT").apply(get(ROUTE))
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON);
    if (!courseIds.isEmpty()) {
      request = request.param("course_ids", courseIds);
    }
    var response = mvc.perform(request).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    assertThat(response.getContentAsString()).doesNotContain("sk-").doesNotContain("secret");
    return json.readTree(response.getContentAsString());
  }

  private static JsonNode level(JsonNode course, String assistance) {
    for (JsonNode level : course.get("levels")) {
      if (assistance.equals(level.get("assistance").asText())) {
        return level;
      }
    }
    throw new AssertionError("level missing: " + assistance);
  }

  // Fixtures

  private UUID ownCourse() {
    UUID id = UUID.randomUUID();
    ownCourse(id);
    for (String function : List.of("tutor", "code_agent")) {
      jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
          + " values (?,?,?)", id, function, systemDeployment);
    }
    when(memberships.membership(eq(id), eq(student), any())).thenReturn(new Membership("STUDENT", "ACTIVE"));
    return id;
  }

  private UUID course(String mode) {
    UUID id = ownCourse();
    jdbc.update("insert into llm.course_student_key_policy(organization_id,course_cohort_id,practice_mode,"
        + "assessment_mode,updated_by,updated_at) values (?,?,?,'SYSTEM_ONLY',?,now())",
        TestOrganization.ID, id, mode, TEACHER);
    return id;
  }

  private void credential(UUID id, String providerKey, String configuration) {
    var secret = crypto.encrypt("{\"apiKey\":\"sk-admin-" + providerKey + "-0011223344556677\"}");
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state)"
        + " values (?,?,?,?,?::jsonb,?,?,'sk-a...6677',?,'ACTIVE')", TestOrganization.ID, id, providerKey,
        "BYOK " + providerKey + " " + id, configuration, secret.value(), secret.nonce(), TEACHER);
  }

  private void deployment(UUID id, UUID credential, String providerKey, String model) {
    jdbc.update("insert into llm.model_deployments(id,credential_id,provider_key,adapter_version,model_id,"
        + "model_version,capabilities,evaluator_state) values (?,?,?,'1',?,'1','{}'::jsonb,"
        + "'CANDIDATE')", id, credential, providerKey, model);
  }

  private void enable(UUID deployment, boolean tutor, boolean codeAgent) {
    // El ADMIN acepta el modelo para ASISTIDO y AGENTE: Gemini no tiene retención conocida.
    jdbc.update("insert into llm.byok_enabled_model(organization_id,deployment_id,tutor_enabled,code_agent_enabled,"
        + "updated_by,updated_at,accepted_for_assisted_levels,accepted_by,accepted_at)"
        + " values (?,?,?,?,?,now(),true,?,now())", TestOrganization.ID, deployment, tutor, codeAgent,
        TEACHER, TEACHER);
  }

  private void pin(UUID target, String provider, String function, UUID deployment, String model) {
    jdbc.update("insert into llm.course_student_key_model(organization_id,course_cohort_id,provider,function,"
        + "model_id,deployment_id,position) values (?,?,?,?,?,?,0)", TestOrganization.ID, target, provider,
        function, model, deployment);
  }

  private UUID key(String provider, int priority) {
    var encrypted = crypto.encrypt("{\"apiKey\":\"sk-student-" + provider + "-0123456789abcdef\"}");
    UUID credential = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state,scope,"
        + "owner_user_id) values (?,?,'openai-compatible',?,'{}'::jsonb,?,?,'mask',?,'ACTIVE','STUDENT',?)",
        TestOrganization.ID, credential, "Asistente " + provider, encrypted.value(), encrypted.nonce(), student,
        student);
    jdbc.update("insert into llm.student_assistant_key(id,organization_id,student_id,provider,credential_id,"
        + "status,consent_version,consent_accepted_at,created_at,priority)"
        + " values (?,?,?,?,?,'ACTIVE','byok-v1',now(),now(),?)", UUID.randomUUID(), TestOrganization.ID, student,
        provider, credential, priority);
    return credential;
  }
}
