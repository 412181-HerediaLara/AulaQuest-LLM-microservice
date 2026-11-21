package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.LocalSecret;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.NewCredential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.NewKey;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** El estado de las keys y el aviso de quitar un proveedor salen del padrón del curso en Courses
 * (AC-3, AC-76): un alumno de otro curso de la misma organización no aparece ni se cuenta. */
@Transactional
@TestPropertySource(properties = "llm.student-keys.admitted-providers=openai,gemini")
class CourseStudentKeyRosterIT extends AbstractIntegrationIT {
  @Autowired private StudentAssistantKeyPort keys;
  @MockitoBean private CourseRosterPort roster;

  private final UUID professor = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final Map<UUID, String> padron = new HashMap<>();
  private UUID inCourse;
  private UUID suspended;
  private UUID backupOnly;
  private UUID otherCourse;

  @BeforeEach
  void seed() {
    ownCourse(course);
    ByokCatalogSeed.openAiAndGemini(jdbc, TEACHER);
    ByokCatalogSeed.enableStudentKeys(jdbc, TestOrganization.ID);
    padron.clear();
    when(roster.rolesOf(any(), any())).thenAnswer(call -> new HashMap<>(padron));
    inCourse = student("openai", false);
    suspended = student("gemini", true);
    backupOnly = student("openai", false);
    insertKey(backupOnly, "gemini");
    // Alumno de la misma organización, pero de otro curso: tiene keys y no está en el padrón.
    otherCourse = UUID.randomUUID();
    insertKey(otherCourse, "openai");
    insertKey(otherCourse, "gemini");
    padron.put(UUID.randomUUID(), "PROFESSOR");
  }

  @Test
  void onlyTheCourseRosterAppearsEvenIfAnotherStudentIsRequested() throws Exception {
    JsonNode all = call("/api/llm/courses/" + course + "/student-keys", 200);
    assertThat(all.get("total").asInt()).isEqualTo(3);
    assertThat(all.toString()).doesNotContain(otherCourse.toString());

    JsonNode asked = call("/api/llm/courses/" + course + "/student-keys?student_ids=" + otherCourse + ","
        + inCourse, 200);
    assertThat(asked.get("total").asInt()).isEqualTo(1);
    assertThat(asked.get("students").get(0).get("student_id").asText()).isEqualTo(inCourse.toString());
    assertThat(asked.toString()).doesNotContain(otherCourse.toString());
  }

  @Test
  void withoutFilterItReturnsTheWholeRosterAndASuspendedKeyCountsAsFailing() throws Exception {
    JsonNode all = call("/api/llm/courses/" + course + "/student-keys", 200);

    assertThat(all.get("students")).hasSize(3);
    assertThat(statusOf(all, suspended)).isEqualTo("FAILING");
    assertThat(statusOf(all, inCourse)).isEqualTo("CONFIGURED");
    assertThat(all.get("failing").asInt()).isEqualTo(1);
    assertThat(all.get("without_key").asInt()).isZero();
  }

  @Test
  void providerImpactCountsPrimaryAndBackupOverTheRosterWithoutNamingStudents() throws Exception {
    JsonNode openai = call(impact("openai"), 200);
    assertThat(openai.get("primary_count").asInt()).isEqualTo(2);
    assertThat(openai.get("backup_count").asInt()).isZero();
    assertThat(openai.get("course_id").asText()).isEqualTo(course.toString());

    JsonNode gemini = call(impact("gemini"), 200);
    assertThat(gemini.get("primary_count").asInt()).isEqualTo(1);
    assertThat(gemini.get("backup_count").asInt()).isEqualTo(1);
    assertThat(gemini.toString()).doesNotContain(inCourse.toString()).doesNotContain(suspended.toString())
        .doesNotContain(backupOnly.toString()).doesNotContain(otherCourse.toString()).doesNotContain("student");
  }

  @Test
  void providerImpactRejectsAProviderOutsideTheCatalog() throws Exception {
    call(impact("groq"), 422);
  }

  @Test
  void whenCoursesFailsBothReadsAnswer503() throws Exception {
    when(roster.rolesOf(any(), any())).thenThrow(CatalogCodes.unavailable("Courses no está disponible", "courses",
        new IllegalStateException("down")));

    call("/api/llm/courses/" + course + "/student-keys", 503);
    call(impact("openai"), 503);
  }

  private String impact(String provider) {
    return "/api/llm/courses/" + course + "/student-key-policy/provider-impact?provider=" + provider;
  }

  private JsonNode call(String uri, int status) throws Exception {
    IntegrationIdentityStubState.reset();
    CURSOS_DEL_DOCENTE.add(course);
    CURSOS_CON_PROFESSOR.add(course);
    MockHttpServletRequestBuilder request = GatewayHeaders.humanAs(professor, "PROFESSOR").apply(get(uri))
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON);
    var response = mvc.perform(request).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    return json.readTree(response.getContentAsString());
  }

  private static String statusOf(JsonNode report, UUID student) {
    for (JsonNode item : report.get("students")) {
      if (student.toString().equals(item.get("student_id").asText())) {
        return item.get("status").asText();
      }
    }
    throw new AssertionError("student missing from the report");
  }

  private UUID student(String provider, boolean suspend) {
    UUID student = UUID.randomUUID();
    UUID credential = insertKey(student, provider);
    if (suspend) {
      for (int i = 0; i < 20; i++) {
        keys.markFailing(credential, "STUDENT_KEY_INVALID", Instant.now());
      }
    }
    padron.put(student, "STUDENT");
    return student;
  }

  private UUID insertKey(UUID student, String provider) {
    var encrypted = crypto.encrypt("{}");
    UUID credential = UUID.randomUUID();
    keys.insert(new NewKey(UUID.randomUUID(), TestOrganization.ID, student, provider, new NewCredential(credential,
        "gemini".equals(provider) ? "gemini" : "openai-compatible", "Asistente", Map.of(),
        new LocalSecret(encrypted.value(), encrypted.nonce()), "mask"), "byok-v1", Instant.now()));
    return credential;
  }
}
