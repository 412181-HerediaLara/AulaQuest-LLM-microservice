package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;

/** Uso del tutor por alumno sobre HTTP y PostgreSQL reales. */
class CourseConsumptionHttpStudentsIT extends AbstractCourseReportingHttpIT {
  private static final String ACTION = "consumption.course.students.queried";
  private final UUID first = UUID.randomUUID();
  private final UUID second = UUID.randomUUID();

  @Autowired
  CourseConsumptionHttpStudentsIT(TestRestTemplate client) {
    super(client);
  }

  private void call(UUID user, UUID cohort, String domain, String scope, String instant, int in, int out) {
    jdbc.update("insert into llm.ai_call_log (occurred_at,function_key,provider,model,domain,course_cohort_id,"
        + "user_id,course_ai_enabled,input_tokens,output_tokens,cost_usd,latency_ms,outcome,attempts,"
        + "credential_scope) values (?,'TUTOR','fake','synthetic-http',?,?,?,true,?,?,0.1,100,'OK',1,"
        + "?::llm.provider_credential_scope)", Timestamp.from(Instant.parse(instant)), domain, cohort, user,
        in, out, scope);
  }

  private void seed() {
    call(first, course, "tutor", "GLOBAL", "2024-10-01T08:00:00Z", 100, 20);
    call(first, course, "tutor", "GLOBAL", "2024-10-03T09:00:00Z", 50, 10);
    call(second, course, "tutor", "GLOBAL", "2024-10-02T09:00:00Z", 7, 3);
    // Fuera: otro dominio, key personal, otra cohorte y fuera del período.
    call(UUID.randomUUID(), course, "agent", "GLOBAL", "2024-10-02T10:00:00Z", 1, 1);
    call(UUID.randomUUID(), course, "tutor", "USER", "2024-10-02T10:00:00Z", 1, 1);
    call(UUID.randomUUID(), otherCourse, "tutor", "GLOBAL", "2024-10-02T10:00:00Z", 1, 1);
    call(UUID.randomUUID(), course, "tutor", "GLOBAL", "2024-09-30T10:00:00Z", 1, 1);
  }

  @Test
  void theTeacherSeesOnlyStudentsWithPlatformTutorUseOrderedByLastUse() throws Exception {
    seed();

    var body = report("/students", dates());

    assertThat(body.path("course_cohort_id").asText()).isEqualTo(course.toString());
    assertThat(body.path("has_more").asBoolean()).isFalse();
    assertThat(body.path("total_items").asLong()).isEqualTo(2);
    assertThat(body.path("generated_at").asText()).endsWith("Z");
    var items = body.path("items");
    assertThat(items).hasSize(2);
    assertThat(items.get(0).path("student_id").asText()).isEqualTo(first.toString());
    assertThat(items.get(0).path("calls").asLong()).isEqualTo(2);
    assertThat(items.get(0).path("tokens_in").asLong()).isEqualTo(150);
    assertThat(items.get(0).path("tokens_out").asLong()).isEqualTo(30);
    assertThat(Instant.parse(items.get(0).path("last_used_at").asText())).isEqualTo("2024-10-03T09:00:00Z");
    assertThat(items.get(1).path("student_id").asText()).isEqualTo(second.toString());
    assertThat(items.get(0).fieldNames()).toIterable()
        .containsExactly("student_id", "calls", "tokens_in", "tokens_out", "last_used_at");
    var example = json.readTree(java.nio.file.Files.readString(java.nio.file.Path.of(
        "..", "docs", "contracts", "examples", "consumo-ia", "course-students-usage.json")));
    assertThat(body.fieldNames()).toIterable().containsExactlyElementsOf(example::fieldNames);
    assertThat(items.get(0).fieldNames()).toIterable()
        .containsExactlyElementsOf(example.path("items").get(0)::fieldNames);
    assertThat(audits(ACTION)).isEqualTo(1);
  }

  @Test
  void pagesFollowTheSameOrderAndSayWhetherThereIsMore() throws Exception {
    seed();

    var firstPage = report("/students", Map.of("from", FROM, "to", TO, "page", "0", "size", "1"));
    var secondPage = report("/students", Map.of("from", FROM, "to", TO, "page", "1", "size", "1"));

    assertThat(firstPage.path("has_more").asBoolean()).isTrue();
    assertThat(firstPage.path("items")).hasSize(1);
    assertThat(firstPage.path("items").get(0).path("student_id").asText()).isEqualTo(first.toString());
    assertThat(firstPage.path("total_items").asLong()).isEqualTo(2);
    assertThat(secondPage.path("total_items").asLong()).isEqualTo(2);
    assertThat(secondPage.path("has_more").asBoolean()).isFalse();
    assertThat(secondPage.path("items").get(0).path("student_id").asText()).isEqualTo(second.toString());
  }

  @Test
  void withoutDataTheListIsEmpty() throws Exception {
    var body = report("/students", Map.of("from", "2023-01-01", "to", "2023-01-02"));

    assertThat(body.path("items")).isEmpty();
    assertThat(body.path("has_more").asBoolean()).isFalse();
    assertThat(body.path("total_items").asLong()).isZero();
  }

  @Test
  void anAdminCanReadButAStudentCannot() throws Exception {
    seed();
    body(get(base() + "/students", identity(UUID.randomUUID(), "ADMIN"), dates()), 200);
    body(get(base() + "/students", identity(student, "STUDENT"), dates()), 403);
    assertThat(audits(ACTION)).isEqualTo(1);
  }

  @Test
  void anInvalidPageSizeIsRejectedWithAProblem() throws Exception {
    var problem = body(get(base() + "/students", teacherHeaders(),
        Map.of("from", FROM, "to", TO, "size", "101")), 422);

    assertThat(problem.path("status").asInt()).isEqualTo(422);
  }
}
