package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Lo que fija el ADMIN del cuaderno queda en la fila de su organización: no ve ni
 * pisa la de otra, y solo lista los cursos propios con valores del docente. */
class NotebookInstitutionSettingsIT extends AbstractIntegrationIT {
  private static final String SETTINGS = "/api/llm/admin/notebook/settings";
  private static final String BODY = """
      {"notebook_enabled":true,"student_key_enabled":true,
       "questions":{"period":"WEEKLY","limit":150,"reset_day":3,"reset_hour":8,"reset_minute":30},
       "files":{"max_files":5,"max_file_mb":10,"max_links_and_notes":7},
       "teacher_limits":{"questions":{"daily":100,"weekly":300,"monthly":900},"max_files":20,"max_file_mb":24,"max_links_and_notes":30}}
      """;

  private final UUID otherOrganization = UUID.randomUUID();
  private final UUID ownCourse = UUID.randomUUID();
  private final UUID otherCourse = UUID.randomUUID();

  @BeforeEach
  void seed() {
    jdbc.update("delete from llm.notebook_platform_settings where organization_id in (?, ?)",
        TestOrganization.ID, otherOrganization);
    jdbc.update("insert into llm.notebook_platform_settings (organization_id, notebook_enabled,"
        + " student_key_enabled, interaction_period, reset_day, reset_hour, reset_minute, interaction_limit,"
        + " max_files, max_file_bytes, ceiling_daily, ceiling_weekly, ceiling_monthly,"
        + " ceiling_max_files, ceiling_file_bytes, updated_by) values (?, false, false, 'MONTHLY', 0, 23, 0,"
        + " 10, 1, 1048576, 10, 10, 10, 1, 1048576, ?)", otherOrganization, UUID.randomUUID());
    for (UUID[] pair : new UUID[][] {{ownCourse, TestOrganization.ID}, {otherCourse, otherOrganization}}) {
      jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", pair[0], pair[1]);
      jdbc.update("insert into llm.notebook_course_settings (course_cohort_id, organization_id, max_files,"
          + " updated_by) values (?, ?, 1, ?)", pair[0], pair[1], UUID.randomUUID());
    }
  }

  @Test
  void theAdminSeesAndChangesOnlyTheRowOfTheirOrganization() throws Exception {
    JsonNode before = call(admin(get(SETTINGS)), 200);
    assertThat(before.get("notebook_enabled").asBoolean()).isTrue();
    assertThat(before.has("price_credits")).isFalse();
    assertThat(before.get("updated_at").isNull()).isTrue();
    assertThat(before.get("customized_courses").toString()).contains(ownCourse.toString())
        .doesNotContain(otherCourse.toString());

    JsonNode saved = call(admin(put(SETTINGS).content(BODY)), 200);

    assertThat(saved.get("student_key_enabled").asBoolean()).isTrue();
    assertThat(saved.get("questions").get("reset_day").asInt()).isEqualTo(3);
    assertThat(saved.get("updated_by").asText()).isEqualTo(GatewayHeaders.ADMIN.toString());
    assertThat(jdbc.queryForObject("select interaction_limit from llm.notebook_platform_settings"
        + " where organization_id = ?", Integer.class, TestOrganization.ID)).isEqualTo(150);
    assertThat(jdbc.queryForObject("select interaction_limit from llm.notebook_platform_settings"
        + " where organization_id = ?", Integer.class, otherOrganization)).isEqualTo(10);
    // V305: lo del ADMIN y el DEFAULT 10 de una fila guardada antes.
    assertThat(jdbc.queryForObject("select max_links_and_notes from llm.notebook_platform_settings"
        + " where organization_id = ?", Integer.class, TestOrganization.ID)).isEqualTo(7);
    assertThat(jdbc.queryForObject("select max_links_and_notes from llm.notebook_platform_settings"
        + " where organization_id = ?", Integer.class, otherOrganization)).isEqualTo(10);
    assertThat(saved.get("files").get("max_links_and_notes").asInt()).isEqualTo(7);
  }

  @Test
  void aValueAboveTheTeacherCeilingIsRejectedWithoutSaving() throws Exception {
    JsonNode rejected = call(admin(put(SETTINGS).content(BODY.replace("\"limit\":150", "\"limit\":301"))), 422);

    assertThat(rejected.toString()).contains("questions.limit");
    assertThat(jdbc.queryForObject("select count(*) from llm.notebook_platform_settings where organization_id = ?",
        Integer.class, TestOrganization.ID)).isZero();
  }

  @Test
  void aStudentCannotReadIt() throws Exception {
    var response = mvc.perform(GatewayHeaders.humanAs(UUID.randomUUID(), "STUDENT").apply(get(SETTINGS))
        .header("X-Organization-Id", TestOrganization.ID.toString())).andReturn().getResponse();

    assertThat(response.getStatus()).isEqualTo(403);
  }

  private MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return GatewayHeaders.humanAs(GatewayHeaders.ADMIN, "ADMIN").apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON);
  }

  private JsonNode call(MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(request).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    String content = response.getContentAsString();
    return content.isEmpty() ? json.nullNode() : json.readTree(content);
  }
}
