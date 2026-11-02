package ar.edu.utn.frc.tup.piv.llm.shadow.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.shadow.api.dto.ShadowRunResponse;
import ar.edu.utn.frc.tup.piv.llm.shadow.application.ShadowRunService;
import ar.edu.utn.frc.tup.piv.llm.shadow.domain.ShadowMetrics;
import ar.edu.utn.frc.tup.piv.llm.shadow.domain.ShadowRun;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

class ShadowRunControllerTest {
  private final ShadowRunService service = mock(ShadowRunService.class);
  private final GoldenSetAuthorization auth = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final ShadowRunController controller = new ShadowRunController(service, auth, courses);
  private final UUID course = UUID.randomUUID();
  private final HttpHeaders headers = new HttpHeaders();
  private final CallerIdentity actor =
      new CallerIdentity("admin-service", UUID.randomUUID(), null, null);
  private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

  private ShadowRun run(ShadowRun.State state) {
    return new ShadowRun(
        new ShadowRun.Identity(
            UUID.randomUUID(), course, actor.delegatedUserId(), OffsetDateTime.now()),
        new ShadowRun.Configuration(
            UUID.randomUUID(), UUID.randomUUID(), ShadowRun.Source.TUTOR_CONVERSATIONS, null),
        new ShadowRun.Sampling(10, 10),
        new ShadowRun.Status(state, 0, null, null, null, null));
  }

  private ShadowRun completedRun() {
    var summary =
        new ShadowMetrics.Summary(
            3,
            2,
            1,
            0.5,
            0.25,
            1.0,
            0.5,
            null,
            null,
            List.of(new ShadowMetrics.CaseDelta("ref-1", 1.0, 2.0, 1.0)),
            ShadowMetrics.Recommendation.REVIEW);
    return new ShadowRun(
        new ShadowRun.Identity(
            UUID.randomUUID(), course, actor.delegatedUserId(), OffsetDateTime.now()),
        new ShadowRun.Configuration(
            UUID.randomUUID(), UUID.randomUUID(), ShadowRun.Source.GOLDEN_SET, UUID.randomUUID()),
        new ShadowRun.Sampling(10, 10),
        new ShadowRun.Status(
            ShadowRun.State.COMPLETED,
            100,
            summary,
            null,
            OffsetDateTime.now(),
            OffsetDateTime.now()));
  }

  @Test
  void createRequiresATeacherOfTheCourseAndAnswersAccepted() {
    when(auth.requirePermittedUser()).thenReturn(actor);
    var candidate = UUID.randomUUID();
    var key = UUID.randomUUID();
    var queued = run(ShadowRun.State.QUEUED);
    when(service.enqueue(eq(course), any(), eq(key), eq(actor))).thenReturn(queued);

    var response =
        controller.create(
            course,
            new ShadowRunController.Request(
                candidate, ShadowRun.Source.TUTOR_CONVERSATIONS, null, 10, null),
            key);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(response.getBody()).isEqualTo(ShadowRunResponse.from(queued));
    verify(courses).requireCourseMutation(course, actor);
  }

  @Test
  void readOnlyProfessorCannotCreateShadowRun() {
    when(auth.requirePermittedUser()).thenReturn(actor);
    org.mockito.Mockito.doThrow(new org.springframework.web.server.ResponseStatusException(
            HttpStatus.FORBIDDEN, "El actor no tiene permisos de escritura en este curso"))
        .when(courses).requireCourseMutation(course, actor);

    org.assertj.core.api.Assertions.assertThatThrownBy(() ->
        controller.create(
            course,
            new ShadowRunController.Request(
                UUID.randomUUID(), ShadowRun.Source.TUTOR_CONVERSATIONS, null, 10, null),
            UUID.randomUUID()))
        .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
        .hasMessageContaining("El actor no tiene permisos de escritura en este curso");
  }

  @Test
  void listAndGetAlsoRequireATeacherOfTheCourse() {
    when(auth.requirePermittedUser()).thenReturn(actor);
    var r = run(ShadowRun.State.COMPLETED);
    when(service.list(course)).thenReturn(List.of(r));
    when(service.get(course, r.id())).thenReturn(r);

    assertThat(controller.list(course).items())
        .containsExactly(ShadowRunResponse.from(r));
    assertThat(controller.get(course, r.id())).isEqualTo(ShadowRunResponse.from(r));
    verify(courses, org.mockito.Mockito.times(2)).requireCourseTeacher(course, actor);
  }

  @Test
  void responseSerialisesWithSnakeCaseWireNamesOnly() throws Exception {
    var response = ShadowRunResponse.from(completedRun());

    JsonNode json = mapper.readTree(mapper.writeValueAsString(response));

    assertThat(fieldNames(json))
        .containsExactlyInAnyOrder(
            "id",
            "course_id",
            "baseline_rubric_version_id",
            "candidate_rubric_version_id",
            "source",
            "golden_set_version_id",
            "sample_size",
            "divergence_threshold",
            "state",
            "progress",
            "summary",
            "failure_code",
            "created_by_user_id",
            "created_at",
            "started_at",
            "finished_at");
    assertThat(fieldNames(json.get("summary")))
        .containsExactlyInAnyOrder(
            "total_cases",
            "compared_cases",
            "failed_cases",
            "mae",
            "bias",
            "max_divergence",
            "share_over_threshold",
            "baseline_mae_vs_human",
            "candidate_mae_vs_human",
            "most_divergent",
            "recommendation");
    assertThat(fieldNames(json.get("summary").get("most_divergent").get(0)))
        .containsExactlyInAnyOrder("source_ref", "baseline_final", "candidate_final", "delta");

    assertThat(mapper.writeValueAsString(response))
        .doesNotContain("courseId")
        .doesNotContain("baselineRubricVersionId")
        .doesNotContain("candidateRubricVersionId")
        .doesNotContain("goldenSetVersionId")
        .doesNotContain("sampleSize")
        .doesNotContain("divergenceThreshold")
        .doesNotContain("failureCode")
        .doesNotContain("createdByUserId")
        .doesNotContain("createdAt")
        .doesNotContain("startedAt")
        .doesNotContain("finishedAt")
        .doesNotContain("totalCases")
        .doesNotContain("comparedCases")
        .doesNotContain("failedCases")
        .doesNotContain("maxDivergence")
        .doesNotContain("shareOverThreshold")
        .doesNotContain("baselineMaeVsHuman")
        .doesNotContain("candidateMaeVsHuman")
        .doesNotContain("mostDivergent")
        .doesNotContain("sourceRef")
        .doesNotContain("baselineFinal")
        .doesNotContain("candidateFinal");
  }

  @Test
  void requestDeserialisesFromSnakeCaseWireNames() throws Exception {
    var candidate = UUID.randomUUID();
    var goldenSet = UUID.randomUUID();

    var request =
        mapper.readValue(
            "{\"candidate_rubric_version_id\":\""
                + candidate
                + "\",\"source\":\"GOLDEN_SET\",\"golden_set_version_id\":\""
                + goldenSet
                + "\",\"sample_size\":5,\"divergence_threshold\":2.5}",
            ShadowRunController.Request.class);

    assertThat(request.candidateRubricVersionId()).isEqualTo(candidate);
    assertThat(request.source()).isEqualTo(ShadowRun.Source.GOLDEN_SET);
    assertThat(request.goldenSetVersionId()).isEqualTo(goldenSet);
    assertThat(request.sampleSize()).isEqualTo(5);
    assertThat(request.divergenceThreshold()).isEqualTo(2.5);
  }

  private static List<String> fieldNames(JsonNode node) {
    List<String> names = new ArrayList<>();
    node.fieldNames().forEachRemaining(names::add);
    return names;
  }
}
