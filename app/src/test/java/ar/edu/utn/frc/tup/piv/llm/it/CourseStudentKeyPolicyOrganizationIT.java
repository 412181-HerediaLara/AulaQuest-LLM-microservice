package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Un curso de otra organización responde el mismo 404 uniforme en las rutas de la key del alumno.
 * Sin transacción de test: la dueña del curso tiene que estar confirmada para que la vea el filtro. */
class CourseStudentKeyPolicyOrganizationIT extends AbstractIntegrationIT {
  private static final String UNIFORM_DETAIL = "El recurso solicitado no está disponible";

  private final UUID professor = UUID.randomUUID();
  private final UUID foreignCourse = UUID.randomUUID();
  private final UUID otherOrganization = UUID.randomUUID();

  @BeforeEach
  void registerForeignCourse() {
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)",
        foreignCourse, otherOrganization);
  }

  @AfterEach
  void forgetForeignCourse() {
    jdbc.update("delete from llm.course_organizations where course_id = ?", foreignCourse);
  }

  private MockHttpServletRequestBuilder professor(MockHttpServletRequestBuilder request) {
    IntegrationIdentityStubState.reset();
    CURSOS_DEL_DOCENTE.add(foreignCourse);
    CURSOS_CON_PROFESSOR.add(foreignCourse);
    return GatewayHeaders.humanAs(professor, "PROFESSOR").apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON);
  }

  private JsonNode notFound(MockHttpServletRequestBuilder request) throws Exception {
    var response = mvc.perform(request).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(404);
    return json.readTree(response.getContentAsString());
  }

  @Test
  void everyTeacherRouteOfACourseOfAnotherOrganizationAnswersTheUniform404() throws Exception {
    String base = "/api/llm/courses/" + foreignCourse;
    List<MockHttpServletRequestBuilder> requests = List.of(
        get(base + "/student-key-policy"),
        put(base + "/student-key-policy").content("{\"practice_mode\":\"SYSTEM_ONLY\",\"models\":[]}"),
        delete(base + "/student-key-policy"),
        get(base + "/student-keys"));

    for (MockHttpServletRequestBuilder request : requests) {
      assertThat(notFound(professor(request)).get("detail").asText()).isEqualTo(UNIFORM_DETAIL);
    }
    assertThat(jdbc.queryForObject("select count(*) from llm.course_student_key_policy where course_cohort_id = ?",
        Integer.class, foreignCourse)).isZero();
  }

  @Test
  void practicalCannotReadTheModeOfACourseOfAnotherOrganization() throws Exception {
    var request = get("/api/llm/assistant/student-key-mode?course_id=" + foreignCourse)
        .header("X-Principal-Type", "service").header("X-Service-Id", "practical-challenge-service")
        .header("X-Service-Scopes", "MS,llm.assistant.step")
        .header("X-Organization-Id", TestOrganization.ID.toString());

    assertThat(notFound(request).get("detail").asText()).isEqualTo(UNIFORM_DETAIL);
  }
}
