package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.annotation.DirtiesContext;

/** Cadenas válidas como precondición de rechazos, sin confundir prioridad con ownership. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TeacherModelChainHttpRegressionIT extends AbstractCourseReportingHttpIT {
  private String first;
  private String second;
  private String global;

  @Autowired
  TeacherModelChainHttpRegressionIT(TestRestTemplate client) {
    super(client);
  }

  @BeforeEach
  void prepareDistinctCredentialsAndAValidChain() throws Exception {
    first = ownModel(teacherHeaders(), "first");
    second = ownModel(teacherHeaders(), "second");
    global = fakeDeployment("tutor").toString();
    body(write(path(), HttpMethod.PUT, teacherHeaders(), chain(first, global, 1)), 200);
  }

  @Test
  void aTeacherCanReadAndReorderTheStoredChainUsingOwnAndGlobalModels() throws Exception {
    assertChain(first, global);
    body(write(path(), HttpMethod.PUT, teacherHeaders(), chain(global, first, 1)), 200);
    assertChain(global, first);
    var view = assignment();
    assertThat(view.path("source").asText()).isEqualTo("COURSE");
    assertThat(view.path("assigned_by_user_id").asText()).isEqualTo(teacher.toString());
    assertThat(view.path("assigned_at").asText()).isNotBlank();
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 2})
  void duplicatePrioritiesAreRejectedEvenWhenAllThreeCredentialsAreDifferent(int priority) throws Exception {
    var request = chain(global, first, priority);
    request.withArray("backups").addObject().put("model_deployment_id", second).put("priority", priority);
    var problem = body(write(path(), HttpMethod.PUT, teacherHeaders(), request), 422);
    assertThat(problem.path("detail").asText()).isEqualTo("Las prioridades de respaldo no pueden repetirse");
    assertChain(first, global);
  }

  @ParameterizedTest
  @ValueSource(ints = {-1, 0, 3, Integer.MAX_VALUE})
  void outOfRangePrioritiesCannotReplaceThePreviouslyValidChain(int priority) throws Exception {
    body(write(path(), HttpMethod.PUT, teacherHeaders(), chain(global, first, priority)), 400);
    assertChain(first, global);
  }

  @Test
  void aNullBackupIsRejectedBeforeReplacingTheExistingAssignment() throws Exception {
    var request = json.createObjectNode().put("principal_model_deployment_id", global);
    request.putArray("backups").addNull();
    body(write(path(), HttpMethod.PUT, teacherHeaders(), request), 400);
    assertChain(first, global);
  }

  @Test
  void aBackupWithoutAModelIsRejectedWithoutChangingThePrincipal() throws Exception {
    var request = json.createObjectNode().put("principal_model_deployment_id", global);
    request.putArray("backups").addObject().put("priority", 1);
    body(write(path(), HttpMethod.PUT, teacherHeaders(), request), 400);
    assertChain(first, global);
  }

  @Test
  void aMissingPrincipalCannotClearAnExistingCourseOverride() throws Exception {
    var request = json.createObjectNode();
    request.putArray("backups").addObject().put("model_deployment_id", first).put("priority", 1);
    body(write(path(), HttpMethod.PUT, teacherHeaders(), request), 400);
    assertChain(first, global);
  }

  @Test
  void twoValidBackupsAreSortedByPriorityRegardlessOfRequestOrder() throws Exception {
    var request = chain(global, second, 2);
    request.withArray("backups").addObject().put("model_deployment_id", first).put("priority", 1);
    body(write(path(), HttpMethod.PUT, teacherHeaders(), request), 200);
    var view = assignment();
    assertThat(view.path("principal_model_deployment_id").asText()).isEqualTo(global);
    assertThat(view.path("backups")).hasSize(2);
    assertThat(view.path("backups").get(0).path("model_deployment_id").asText()).isEqualTo(first);
    assertThat(view.path("backups").get(1).path("model_deployment_id").asText()).isEqualTo(second);
  }

  @Test
  void aSingleBackupWithPriorityTwoIsNormalizedToTheFirstOrdinal() throws Exception {
    body(write(path(), HttpMethod.PUT, teacherHeaders(), chain(global, first, 2)), 200);
    assertChain(global, first);
    assertThat(assignment().path("backups").get(0).path("priority").asInt()).isEqualTo(1);
  }

  @Test
  void aTeacherCannotUseThePersonalCredentialOfAnotherTeacher() throws Exception {
    var another = UUID.randomUUID();
    grant(course, another, EDITOR);
    String foreign = ownModel(identity(another, "PROFESSOR"), "foreign");
    body(write(path(), HttpMethod.PUT, teacherHeaders(), chain(foreign, global, 1)), 422);
    assertChain(first, global);
  }

  @ParameterizedTest
  @CsvSource({"PROFESSOR,false", "PROFESSOR_READ_ONLY,false"})
  void readPermissionDoesNotAllowReplacingTheCourseModel(String role, boolean canWrite) throws Exception {
    grant(course, teacher, new Membership(role, "ACTIVE", true, canWrite));
    body(get("/api/llm/courses/" + course + "/model-assignments", teacherHeaders(), Map.of()), 200);
    body(write(path(), HttpMethod.PUT, teacherHeaders(), chain(global, first, 1)), 403);
    assertChain(first, global);
  }

  @Test
  void theSamePayloadCannotAssignThePersonalModelToAnUnauthorizedCohort() throws Exception {
    body(write("/api/llm/courses/" + otherCourse + "/model-assignments/tutor", HttpMethod.PUT,
        teacherHeaders(), chain(first, global, 1)), 403);
    assertChain(first, global);
    assertThat(jdbc.queryForObject("select count(*) from llm.course_function_model_config where course_cohort_id=?",
        Integer.class, otherCourse)).isZero();
  }

  private String ownModel(HttpHeaders headers, String label) throws Exception {
    var credential = json.createObjectNode().put("provider_key", "fake")
        .put("display_name", "HTTP " + label + " " + UUID.randomUUID());
    credential.putObject("configuration");
    credential.putObject("secrets");
    String key = body(write("/api/llm/me/provider-credentials", HttpMethod.POST, headers, credential), 200)
        .path("id").asText();
    var request = json.createObjectNode().put("model_id", "fake-tutor-valid");
    return body(write("/api/llm/me/provider-credentials/" + key + "/models", HttpMethod.POST, headers, request), 200)
        .path("id").asText();
  }

  private ObjectNode chain(String principal, String backup, int priority) {
    var request = json.createObjectNode().put("principal_model_deployment_id", principal);
    request.putArray("backups").addObject().put("model_deployment_id", backup).put("priority", priority);
    return request;
  }

  private String path() {
    return "/api/llm/courses/" + course + "/model-assignments/tutor";
  }

  private JsonNode assignment() throws Exception {
    var items = body(get("/api/llm/courses/" + course + "/model-assignments", teacherHeaders(), Map.of()), 200);
    for (JsonNode item : items.path("items")) {
      if ("TUTOR".equals(item.path("function").asText())) {
        return item;
      }
    }
    throw new AssertionError("No se encontró la asignación TUTOR");
  }

  private void assertChain(String principal, String backup) throws Exception {
    var current = assignment();
    assertThat(current.path("principal_model_deployment_id").asText()).isEqualTo(principal);
    assertThat(current.path("backups")).hasSize(1);
    assertThat(current.path("backups").get(0).path("model_deployment_id").asText()).isEqualTo(backup);
  }
}
