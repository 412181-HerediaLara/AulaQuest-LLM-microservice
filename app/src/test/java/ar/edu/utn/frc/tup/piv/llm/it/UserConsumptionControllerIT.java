package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Etapa 4 (HU E): consumo y dinero por profesor y por alumno, con Postgres real. */
@DisplayName("GET /api/llm/admin/consumption/users")
class UserConsumptionControllerIT extends AbstractIntegrationIT {

  private static final String USERS = "/api/llm/admin/consumption/users";
  private static final String COURSES = "/api/llm/admin/consumption/courses";
  private static final Path EXAMPLES = Path.of("..", "docs", "contracts", "examples", "consumo-ia");
  private static final UUID C1 = UUID.fromString("c0a80101-0000-4000-8000-000000000001");
  private static final UUID C2 = UUID.fromString("c0a80101-0000-4000-8000-000000000003");
  private static final UUID S1 = UUID.fromString("7b1d6c1e-4d7a-4f4e-9a55-0c2f1d3b8a10");
  private static final UUID S2 = UUID.fromString("a41f7c33-92d0-4a6b-8c1e-3b5d7f9e2a64");
  private static final UUID S3 = UUID.fromString("e2b86d15-6c47-4f08-b9a3-1d4c8e7f5a20");
  private static final UUID S4 = UUID.fromString("44444444-4444-4444-8444-444444444444");
  private static final UUID S5 = UUID.fromString("55555555-5555-4555-8555-555555555555");
  private static final UUID PROFESSOR = UUID.fromString("5c9d2e7a-1b34-4c58-8f0a-6e2d9b7a4c10");
  private static final UUID TUTOR_ONLY = UUID.fromString("22222222-2222-4222-8222-222222222222");
  private static final UUID RAG_ONLY = UUID.fromString("33333333-3333-4333-8333-333333333333");

  @MockitoBean
  private CourseRosterPort roster;

  /** Roster que informa Cursos: RAG_ONLY no figura en ninguna cohorte. */
  private static Map<UUID, String> rosterOfEveryCohort() {
    Map<UUID, String> roles = new HashMap<>();
    for (UUID student : List.of(S1, S2, S3, S4, S5, TUTOR_ONLY)) {
      roles.put(student, "STUDENT");
    }
    roles.put(PROFESSOR, "PROFESSOR");
    return roles;
  }

  @BeforeEach
  void seed() {
    when(roster.reportRoles(any(), any())).thenReturn(rosterOfEveryCohort());
    purgeCallLog(null);
    // Las cohortes pertenecen a la organización de test antes de los inserts de consumo.
    ownCourse(C1);
    ownCourse(C2);
    // Las dos tablas son append-only (V91): el trigger rechaza DELETE, no TRUNCATE.
    jdbc.execute("truncate llm.gateway_economic_initializations, llm.student_ai_allocation, llm.course_ai_budget");
    jdbc.update(
        "insert into llm.course_ai_budget (course_cohort_id, version, total_usd, created_by)"
            + " values (?, 1, 10.0000, ?)",
        C1,
        PROFESSOR);
    allocation(C1, S1, "2.0000");
    allocation(C1, S2, "1.4000");
    allocation(C1, S3, "3.0000");
    allocation(C1, S5, "0.0000");
    call(S1, C1, "tutor", "0.45", 9100, true);
    call(S2, C1, "agent", "0.90", 18800, true);
    call(S3, C1, "evaluator", "0.10", 2100, true);
    call(TUTOR_ONLY, C1, "tutor", "0.05", 100, true);
    call(PROFESSOR, C1, "generator", "0.10", 3800, true);
    call(RAG_ONLY, C1, "rag", "0.20", 500, true);
    call(S4, C2, "tutor", "0.30", 700, false);
  }

  private void allocation(UUID course, UUID student, String amount) {
    jdbc.update(
        "insert into llm.student_ai_allocation (course_cohort_id, student_id, allocated_usd,"
            + " source, idempotency_key, created_by) values (?, ?, ?, 'PROFESSOR_ASSIGNMENT', ?, ?)",
        course,
        student,
        new BigDecimal(amount),
        UUID.randomUUID(),
        PROFESSOR);
  }

  private void call(UUID user, UUID course, String domain, String cost, int tokens, boolean aiEnabled) {
    jdbc.update(
        "insert into llm.ai_call_log (occurred_at, function_key, provider, model, domain,"
            + " course_cohort_id, user_id, course_ai_enabled, input_tokens, output_tokens,"
            + " cost_usd, latency_ms, outcome, attempts) values (?, 'TUTOR', 'acme', 'm1', ?,"
            + " ?, ?, ?, ?, 0, ?, 100, 'OK', 1)",
        Timestamp.from(Instant.now()),
        domain,
        course,
        user,
        aiEnabled,
        tokens,
        new BigDecimal(cost));
  }

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "backoffice-service")
        .header("X-Service-Scopes", "llm.golden-set.manage")
        .header("X-Delegated-User", TEACHER.toString())
        .header("X-Actor-Id", TEACHER.toString())
        .header("X-User-Roles", "ADMIN");
  }

  private JsonNode coursePage(int page, String sort) throws Exception {
    var response = mvc.perform(admin(get(COURSES).param("include_non_ai", "true")
        .param("page", String.valueOf(page)).param("size", "1").param("sort", sort)))
        .andExpect(status().isOk()).andReturn().getResponse();
    return json.readTree(response.getContentAsString());
  }

  private JsonNode query(String... params) throws Exception {
    var request = admin(get(USERS));
    for (int i = 0; i < params.length; i += 2) {
      request = request.param(params[i], params[i + 1]);
    }
    return json.readTree(mvc.perform(request).andReturn().getResponse().getContentAsString());
  }

  private MockHttpServletResponse raw(String... params) throws Exception {
    var request = admin(get(USERS));
    for (int i = 0; i < params.length; i += 2) {
      request = request.param(params[i], params[i + 1]);
    }
    return mvc.perform(request).andReturn().getResponse();
  }

  private static List<String> ids(JsonNode body) {
    var ids = new ArrayList<String>();
    body.get("items").forEach(item -> ids.add(item.get("user_id").asText()));
    return ids;
  }

  private static List<String> keys(JsonNode node) {
    var names = new ArrayList<String>();
    node.fieldNames().forEachRemaining(names::add);
    return names.stream().sorted().toList();
  }

  private static String id(UUID uuid) {
    return uuid.toString();
  }

  private JsonNode example(String file) throws Exception {
    return json.readTree(Files.readString(EXAMPLES.resolve(file)));
  }

  @Test
  @DisplayName("CA1 y Escenario 1: el alumno trae asignado, consumido, restante, llamadas y tokens")
  void studentsCarryAllocatedConsumedAndRemaining() throws Exception {
    var body = query("role", "STUDENT");

    assertThat(body.get("role").asText()).isEqualTo("STUDENT");
    assertThat(body.get("estimated").asBoolean()).isTrue();
    assertThat(body.get("include_non_ai").asBoolean()).isFalse();
    assertThat(ids(body)).containsExactly(id(S2), id(S1), id(S3), id(TUTOR_ONLY), id(S5));
    var s1 = body.get("items").get(1);
    assertThat(s1.get("user_id").asText()).isEqualTo(id(S1));
    assertThat(s1.get("course_cohort_id").asText()).isEqualTo(id(C1));
    assertThat(s1.get("allocated_usd").asText()).isEqualTo("2.0000");
    assertThat(s1.get("consumed_usd").asText()).isEqualTo("0.4500");
    assertThat(s1.get("remaining_usd").asText()).isEqualTo("1.5500");
    assertThat(s1.get("calls").asInt()).isEqualTo(1);
    assertThat(s1.get("tokens").asInt()).isEqualTo(9100);
    var withoutAllocation = body.get("items").get(3);
    assertThat(withoutAllocation.get("allocated_usd").asText()).isEqualTo("0.0000");
    assertThat(withoutAllocation.get("remaining_usd").asText()).isEqualTo("-0.0500");
    var allocatedButSilent = body.get("items").get(4);
    assertThat(allocatedButSilent.get("calls").asInt()).isZero();
    assertThat(allocatedButSilent.get("remaining_usd").asText()).isEqualTo("0.0000");
  }

  @Test
  @DisplayName("CA3: trae el total, lo asignado y lo disponible de cada curso de la pagina")
  void coursePoolsComeWithThePage() throws Exception {
    var body = query("role", "STUDENT");

    assertThat(body.get("course_pools")).hasSize(1);
    var pool = body.get("course_pools").get(0);
    assertThat(pool.get("course_cohort_id").asText()).isEqualTo(id(C1));
    assertThat(pool.get("total_usd").asText()).isEqualTo("10.0000");
    assertThat(pool.get("allocated_usd").asText()).isEqualTo("6.4000");
    assertThat(pool.get("available_usd").asText()).isEqualTo("3.6000");
  }

  @Test
  void groupsCoursesBeforePagingAndKeepsTheTotalOnAnEmptyPage() throws Exception {
    var first = coursePage(0, "consumed,desc");
    var second = coursePage(1, "consumed,desc");
    var beyond = coursePage(2, "consumed,desc");

    assertThat(first.path("page").path("total_items").asInt()).isEqualTo(2);
    var course = first.path("items").get(0);
    assertThat(course.path("course_cohort_id").asText()).isEqualTo(id(C1));
    assertThat(course.path("consumed_usd").asText()).isEqualTo("1.5000");
    assertThat(keys(course)).doesNotContain("user_id", "name");
    assertThat(second.path("items").get(0).path("course_cohort_id").asText()).isEqualTo(id(C2));
    assertThat(beyond.path("items")).isEmpty();
    assertThat(beyond.path("page").path("total_items").asInt()).isEqualTo(2);
  }

  @Test
  void ordersByAvailableCourseAndProfessorNamesWithoutReturningNames() throws Exception {
    when(roster.courseName(eq(C1), any())).thenReturn("Zoología");
    when(roster.courseName(eq(C2), any())).thenReturn("Álgebra");
    assertThat(coursePage(0, "course,asc").path("items").get(0).path("course_cohort_id").asText())
        .isEqualTo(id(C2));

    var other = UUID.randomUUID();
    call(other, C1, "generator", "0.05", 200, true);
    var roles = rosterOfEveryCohort();
    roles.put(other, "TEACHER");
    when(roster.reportDirectory(eq(C1), any())).thenReturn(new CourseRosterPort.ReportDirectory(
        roles, Map.of(other, "Álvaro", PROFESSOR, "Zoe")));
    var first = query("role", "PROFESSOR", "size", "1", "sort", "user,asc");
    var second = query("role", "PROFESSOR", "size", "1", "page", "1", "sort", "user,asc");
    assertThat(ids(first)).containsExactly(id(other));
    assertThat(ids(second)).containsExactly(id(PROFESSOR));
    assertThat(first.toString()).doesNotContain("Álvaro", "Zoe");
    verify(roster, times(2)).reportDirectory(eq(C1), any());
    assertThat(ids(query("role", "PROFESSOR", "user_id", id(PROFESSOR)))).containsExactly(id(PROFESSOR));
  }

  @Test
  void invalidCourseSortUsesTheConsumptionProblemContract() throws Exception {
    mvc.perform(admin(get(COURSES).param("sort", "cost,wrong")))
        .andExpect(status().isUnprocessableEntity());
  }

  @Test
  @DisplayName("CA2: la pestaña de profesores usa la membresía real, sin dinero asignado")
  void professorsHaveNoAllocation() throws Exception {
    var body = query("role", "PROFESSOR");

    assertThat(ids(body)).containsExactly(id(PROFESSOR));
    var item = body.get("items").get(0);
    assertThat(item.get("allocated_usd").asText()).isEqualTo("0.0000");
    assertThat(item.get("consumed_usd").asText()).isEqualTo("0.1000");
    assertThat(item.get("remaining_usd").asText()).isEqualTo("0.0000");
    assertThat(item.get("tokens").asInt()).isEqualTo(3800);
  }

  @Test
  void aProfessorWithHistoricalStudentAllocationKeepsTheExistingMoneyContract() throws Exception {
    allocation(C1, PROFESSOR, "1.0000");
    var body = query("role", "PROFESSOR");
    var item = body.get("items").get(0);
    assertThat(item.get("allocated_usd").asText()).isEqualTo("0.0000");
    assertThat(item.get("remaining_usd").asText()).isEqualTo("0.0000");
    assertThat(item.get("consumed_usd").asText()).isEqualTo("0.1000");
    assertThat(jdbc.queryForObject("select allocated_usd from llm.student_ai_allocation"
        + " where course_cohort_id = ? and student_id = ?", BigDecimal.class, C1, PROFESSOR))
        .isEqualByComparingTo("1.0000");
  }

  @Test
  @DisplayName("Un usuario sin membresía reconocida no aparece en ninguna pestaña")
  void aUserWithoutRecognizedMembershipHasNoRole() throws Exception {
    var all = ids(query("role", "STUDENT"));
    all.addAll(ids(query("role", "PROFESSOR")));

    assertThat(all).doesNotContain(id(RAG_ONLY));
  }

  @Test
  void aStudentUsingRagIsIncludedAccordingToCoursesRatherThanDomain() throws Exception {
    Map<UUID, String> withRag = rosterOfEveryCohort();
    withRag.put(RAG_ONLY, "STUDENT");
    when(roster.reportRoles(any(), any())).thenReturn(withRag);
    assertThat(ids(query("role", "STUDENT"))).contains(id(RAG_ONLY));
    assertThat(ids(query("role", "PROFESSOR"))).doesNotContain(id(RAG_ONLY));
  }

  @Test
  @DisplayName("Una cohorte inactiva en Cursos deja a sus usuarios afuera sin tirar la página")
  void anInactiveCohortDoesNotBreakTheView() throws Exception {
    when(roster.reportRoles(eq(C2), any())).thenReturn(Map.of());
    assertThat(raw("role", "STUDENT", "include_non_ai", "true").getStatus()).isEqualTo(200);
    assertThat(ids(query("role", "STUDENT", "include_non_ai", "true")))
        .contains(id(S1)).doesNotContain(id(S4));
  }

  @Test
  @DisplayName("Cursos se consulta una vez por cohorte, no una vez por usuario")
  void coursesIsAskedOncePerCohort() throws Exception {
    query("role", "STUDENT", "include_non_ai", "true");
    verify(roster, times(1)).reportRoles(eq(C1), any());
    verify(roster, times(1)).reportRoles(eq(C2), any());
  }

  @Test
  void coursesFailureIsAnExplicit503InsteadOfAnEmptyPage() throws Exception {
    when(roster.reportRoles(any(), any()))
        .thenThrow(ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes.unavailable(
            "Courses no disponible", "courses", null));
    assertThat(raw("role", "STUDENT").getStatus()).isEqualTo(503);
  }

  @Test
  @DisplayName("CA2: include_non_ai=true suma el curso sin IA y course_cohort_id acota")
  void nonAiCoursesOnlyCountWhenAskedAndTheCourseFilterNarrows() throws Exception {
    var byDefault = query("role", "STUDENT");
    var all = query("role", "STUDENT", "include_non_ai", "true");
    var onlyC2 = query("role", "STUDENT", "include_non_ai", "true", "course_cohort_id", id(C2));

    assertThat(ids(byDefault)).doesNotContain(id(S4));
    assertThat(ids(all)).containsExactly(id(S2), id(S1), id(S4), id(S3), id(TUTOR_ONLY), id(S5));
    assertThat(all.get("include_non_ai").asBoolean()).isTrue();
    assertThat(all.get("course_pools")).hasSize(2);
    assertThat(ids(onlyC2)).containsExactly(id(S4));
    assertThat(onlyC2.get("course_pools").get(0).get("total_usd").asText()).isEqualTo("0.0000");
  }

  @Test
  @DisplayName("La paginacion respeta page y size y cuenta el total")
  void paginationCountsTheTotal() throws Exception {
    var first = query("role", "STUDENT", "size", "2");
    var second = query("role", "STUDENT", "size", "2", "page", "1");

    assertThat(ids(first)).containsExactly(id(S2), id(S1));
    assertThat(ids(second)).containsExactly(id(S3), id(TUTOR_ONLY));
    assertThat(first.get("page").get("total_items").asInt()).isEqualTo(5);
    assertThat(first.get("page").get("total_pages").asInt()).isEqualTo(3);
    assertThat(second.get("page").get("number").asInt()).isEqualTo(1);
    assertThat(query("role", "STUDENT", "page", "9").get("items")).isEmpty();
  }

  @Test
  @DisplayName("La forma coincide con los ejemplos del contrato y no trae contenido")
  void theShapeMatchesTheContractExamplesAndCarriesNoContent() throws Exception {
    var students = query("role", "STUDENT");
    var professors = query("role", "PROFESSOR");

    var studentsExample = example("users-students.json");
    assertThat(keys(students)).isEqualTo(keys(studentsExample));
    assertThat(keys(students.get("items").get(0))).isEqualTo(keys(studentsExample.get("items").get(0)));
    assertThat(keys(students.get("course_pools").get(0)))
        .isEqualTo(keys(studentsExample.get("course_pools").get(0)));
    assertThat(keys(students.get("page"))).isEqualTo(keys(studentsExample.get("page")));
    assertThat(keys(professors)).isEqualTo(keys(example("users-professors.json")));
    var text = students.toString();
    assertThat(text).doesNotContainIgnoringCase("prompt").doesNotContain("generator").doesNotContain("acme");
  }

  @Test
  @DisplayName("Parametros invalidos responden 422 con el nombre del parametro")
  void invalidParametersAre422() throws Exception {
    for (String[] bad :
        List.of(
            new String[] {"role", ""},
            new String[] {"role", "TEACHER"},
            new String[] {"role", "STUDENT", "size", "101"},
            new String[] {"role", "STUDENT", "size", "0"},
            new String[] {"role", "STUDENT", "page", "-1"},
            new String[] {"role", "STUDENT", "page", "uno"},
            new String[] {"role", "STUDENT", "course_cohort_id", "no-es-uuid"},
            new String[] {"role", "STUDENT", "include_non_ai", "si"})) {
      var response = raw(bad);

      assertThat(response.getStatus()).as(String.join(",", bad)).isEqualTo(422);
      var problem = json.readTree(response.getContentAsString());
      assertThat(problem.get("error").asText()).isEqualTo("invalid_parameter");
      assertThat(problem.get("parameter").asText()).isIn("role", "size", "page", "course_cohort_id", "include_non_ai");
    }
  }

  private int auditRows() {
    return jdbc.queryForObject(
        "select count(*) from llm.audit_events where action = 'consumption.users.queried'",
        Integer.class);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("CA4: cada consulta deja quien, cuando y con que filtros; nunca el resultado")
  void everyQueryIsAuditedWithItsFiltersButNotItsResult(boolean human) throws Exception {
    int before = auditRows();
    var request = get(USERS).param("role", "STUDENT").param("course_cohort_id", id(C1))
        .param("include_non_ai", "true").param("size", "5");
    if (human) {
      request.header("X-Principal-Type", "user").header("X-User-Id", TEACHER.toString())
          .header("X-User-Roles", "ADMIN");
    } else {
      request = admin(request);
    }
    String requestId = UUID.randomUUID().toString();
    String trace = "00-12345678901234567890123456789012-1234567890123456-01";
    mvc.perform(request.header("X-Request-Id", requestId).header("traceparent", trace))
        .andExpect(status().isOk());

    assertThat(auditRows()).isEqualTo(before + 1);
    var audit =
        jdbc.queryForMap(
            "select actor_user_id, actor_service, resource_type, request_id, traceparent, details::text as details"
                + " from llm.audit_events where action = 'consumption.users.queried'"
                + " order by occurred_at desc limit 1");
    assertThat(audit.get("actor_user_id")).isEqualTo(TEACHER);
    // actor_service stores CallerIdentity.serviceId: historically a UUID for humans.
    // actor_user_id keeps the administrator UUID; both assertions are intentional.
    assertThat(audit.get("actor_service")).isEqualTo(human ? TEACHER.toString() : "backoffice-service");
    assertThat(audit.get("request_id")).isEqualTo(requestId);
    assertThat(audit.get("traceparent")).isEqualTo(trace);
    assertThat(audit.get("resource_type")).isEqualTo("ai-consumption-users");
    var details = json.readTree(audit.get("details").toString());
    assertThat(details.get("role").asText()).isEqualTo("STUDENT");
    assertThat(details.get("course_cohort_id").asText()).isEqualTo(id(C1));
    assertThat(details.get("include_non_ai").asBoolean()).isTrue();
    assertThat(details.get("size").asInt()).isEqualTo(5);
    assertThat(details.get("page").asInt()).isZero();
    assertThat(audit.get("details").toString())
        .doesNotContain(id(S1))
        .doesNotContain("0.4500")
        .doesNotContain("items");
  }

  @Test
  @DisplayName("Una consulta sin curso queda auditada con el curso en nulo")
  void aQueryWithoutACourseIsAuditedWithANullCourse() throws Exception {
    query("role", "PROFESSOR");

    var details =
        json.readTree(
            jdbc.queryForObject(
                "select details::text from llm.audit_events where action ="
                    + " 'consumption.users.queried' order by occurred_at desc limit 1",
                String.class));
    assertThat(details.get("role").asText()).isEqualTo("PROFESSOR");
    assertThat(details.get("course_cohort_id").isNull()).isTrue();
  }

  @Test
  @DisplayName("CA5: profesor, alumno y servicio sin scope reciben 403 o 401, sin datos y sin auditoria")
  void nonAdminCallersAreRejectedWithoutDataOrAudit() throws Exception {
    int before = auditRows();
    var teacher = asTeacher(get(USERS).param("role", "STUDENT"), C1);
    var learner =
        get(USERS)
            .param("role", "STUDENT")
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "practice-service")
            .header("X-Service-Scopes", "llm.tutor.interact")
            .header("X-Delegated-User", S1.toString())
            .header("X-User-Roles", "STUDENT");
    var noScope =
        get(USERS)
            .param("role", "STUDENT")
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "backoffice-service")
            .header("X-Service-Scopes", "llm.tutor.interact")
            .header("X-Delegated-User", TEACHER.toString())
            .header("X-Actor-Id", TEACHER.toString())
            .header("X-User-Roles", "ADMIN");
    var anonymous = get(USERS).param("role", "STUDENT");
    var humanStudent = get(USERS).param("role", "STUDENT")
        .header("X-Principal-Type", "user").header("X-User-Id", S1.toString())
        .header("X-User-Roles", "STUDENT");
    var humanProfessor = get(USERS).param("role", "STUDENT")
        .header("X-Principal-Type", "user").header("X-User-Id", PROFESSOR.toString())
        .header("X-User-Roles", "PROFESSOR");

    var rejected =
        List.of(
            mvc.perform(teacher).andReturn().getResponse(),
            mvc.perform(learner).andReturn().getResponse(),
            mvc.perform(noScope).andReturn().getResponse(),
            mvc.perform(anonymous).andReturn().getResponse(),
            mvc.perform(humanStudent).andReturn().getResponse(),
            mvc.perform(humanProfessor).andReturn().getResponse());

    assertThat(rejected.get(0).getStatus()).isEqualTo(403);
    assertThat(rejected.get(1).getStatus()).isEqualTo(403);
    assertThat(rejected.get(2).getStatus()).isIn(401, 403);
    assertThat(rejected.get(3).getStatus()).isEqualTo(401);
    assertThat(rejected.get(4).getStatus()).isEqualTo(403);
    assertThat(rejected.get(5).getStatus()).isEqualTo(403);
    for (var response : rejected) {
      assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
      assertThat(response.getContentAsString())
          .doesNotContain("user_id")
          .doesNotContain(id(S1))
          .doesNotContain("course_pools");
    }
    assertThat(auditRows()).isEqualTo(before);
  }

  @Test
  @DisplayName("Un parametro invalido responde 422 y no deja auditoria")
  void invalidParametersLeaveNoAudit() throws Exception {
    int before = auditRows();

    mvc.perform(admin(get(USERS).param("role", "TEACHER"))).andExpect(status().isUnprocessableEntity());
    mvc.perform(admin(get(USERS).param("role", "STUDENT").param("size", "500")))
        .andExpect(status().isUnprocessableEntity());

    assertThat(auditRows()).isEqualTo(before);
  }
}
