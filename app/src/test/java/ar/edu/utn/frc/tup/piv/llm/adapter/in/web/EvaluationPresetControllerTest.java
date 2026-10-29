package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures.assertWriteForbidden;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures.readOnlyTeacher;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures.writerTeacher;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.PublishPresetRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset.ClonedRubricResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset.PresetDetailResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset.PresetPageResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService.ClonedRubric;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService.PublishPresetCommand;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetPage;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetVisibility;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class EvaluationPresetControllerTest {
  private final EvaluationPresetService service = mock(EvaluationPresetService.class);
  private final GoldenSetAuthorization authorization = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courseAuthorization = mock(CourseAuthorization.class);
  private final EvaluationPresetController controller =
      new EvaluationPresetController(service, authorization, courseAuthorization);
  private final CallerIdentity actor =
      new CallerIdentity("admin-service", UUID.randomUUID(), "req-1", null);

  @Test
  void listResolvesTheCallerAndDelegates() {
    var page = new PresetPage(List.of(), 0, 0, 20);
    when(authorization.requirePermittedUser()).thenReturn(actor);
    when(service.findAvailable(eq(actor), isNull(), eq("java"), eq(0), eq(20))).thenReturn(page);

    assertThat(controller.list("java", null, 0, 20)).isEqualTo(PresetPageResponse.from(page));
  }

  @Test
  void getResolvesTheCallerAndDelegates() {
    PresetDetail preset = preset();
    when(authorization.requirePermittedUser()).thenReturn(actor);
    when(service.findById(preset.id(), null, actor)).thenReturn(preset);

    assertThat(controller.get(preset.id(), null)).isEqualTo(PresetDetailResponse.from(preset));
  }

  @Test
  void publishMapsTheRequestAndAnswers201WithLocation() {
    PresetDetail preset = preset();
    UUID key = UUID.randomUUID();
    UUID rubric = UUID.randomUUID();
    UUID goldenSet = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    when(authorization.requirePermittedUser()).thenReturn(actor);
    when(service.publish(any(), any(), any())).thenReturn(preset);

    var response =
        controller.publish(
            new PublishPresetRequest("T", "D", "Ana", PresetVisibility.PRIVATE, null, rubric, goldenSet), key);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(response.getHeaders().getLocation())
        .hasToString("/api/llm/evaluation-presets/" + preset.id());
    assertThat(response.getBody()).isEqualTo(PresetDetailResponse.from(preset));
    ArgumentCaptor<PublishPresetCommand> command = ArgumentCaptor.forClass(PublishPresetCommand.class);
    verify(service).publish(command.capture(), any(), any());
    assertThat(command.getValue())
        .isEqualTo(new PublishPresetCommand("T", "D", "Ana", PresetVisibility.PRIVATE, null,
            new EvaluationPresetService.PresetSources(rubric, goldenSet)));
  }

  @Test
  void cloneRequiresATeacherOfTheTargetCourseAndAnswers201() {
    UUID presetId = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    var cloned = new ClonedRubric(UUID.randomUUID(), UUID.randomUUID(), 1, "T", "DRAFT", 1, "MODULAR_CUSTOM", "", List.of());
    when(authorization.requirePermittedUser()).thenReturn(actor);
    when(service.clonePresetToCourse(presetId, course, actor, key)).thenReturn(cloned);

    var response = controller.cloneToCourse(presetId, course, key);

    verify(courseAuthorization).requireCourseMutation(course, actor);
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(response.getHeaders().getLocation())
        .hasToString("/api/llm/courses/" + course + "/rubrics/" + cloned.id());
    assertThat(response.getBody()).isEqualTo(ClonedRubricResponse.from(cloned));
  }

  @Test
  void cloneByANonTeacherIsRejectedBeforeTouchingTheService() {
    UUID course = UUID.randomUUID();
    when(authorization.requirePermittedUser()).thenReturn(actor);
    doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
        .when(courseAuthorization)
        .requireCourseMutation(course, actor);

    assertThatThrownBy(() -> controller.cloneToCourse(UUID.randomUUID(), course, UUID.randomUUID()))
        .isInstanceOf(ResponseStatusException.class);
    verifyNoInteractions(service);
  }

  @Test
  void aReadOnlyTeacherCannotClonePresetToCourse() {
    UUID presetId = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    when(authorization.requirePermittedUser()).thenReturn(actor);
    var localController = new EvaluationPresetController(service, authorization, readOnlyTeacher());

    assertWriteForbidden(() -> localController.cloneToCourse(presetId, course, key));
    verifyNoInteractions(service);
  }

  @Test
  void aWriterTeacherCanClonePresetToCourse() {
    UUID presetId = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    var cloned = new ClonedRubric(UUID.randomUUID(), UUID.randomUUID(), 1, "T", "DRAFT", 1, "MODULAR_CUSTOM", "", List.of());
    when(authorization.requirePermittedUser()).thenReturn(actor);
    when(service.clonePresetToCourse(presetId, course, actor, key)).thenReturn(cloned);
    var localController = new EvaluationPresetController(service, authorization, writerTeacher());

    var response = localController.cloneToCourse(presetId, course, key);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    verify(service).clonePresetToCourse(presetId, course, actor, key);
  }

  @Test
  void publishToCourseByAReadOnlyTeacherIsForbiddenAndNeverReachesTheService() {
    UUID course = UUID.randomUUID();
    when(authorization.requirePermittedUser()).thenReturn(actor);
    var localController = new EvaluationPresetController(service, authorization, readOnlyTeacher());
    var request = new PublishPresetRequest(
        "T", "D", "Ana", PresetVisibility.COURSE, course, UUID.randomUUID(), null);

    assertWriteForbidden(() -> localController.publish(request, UUID.randomUUID()));
    verifyNoInteractions(service);
  }

  @Test
  void publishToCourseByAWriterTeacherAnswers201() {
    PresetDetail preset = preset();
    UUID course = UUID.randomUUID();
    when(authorization.requirePermittedUser()).thenReturn(actor);
    when(service.publish(any(), any(), any())).thenReturn(preset);
    var localController = new EvaluationPresetController(service, authorization, writerTeacher());
    var request = new PublishPresetRequest(
        "T", "D", "Ana", PresetVisibility.COURSE, course, UUID.randomUUID(), null);

    var response = localController.publish(request, UUID.randomUUID());

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    verify(service).publish(any(), eq(actor), any());
  }

  @Test
  void publishWithoutCourseByAReadOnlyTeacherStillAnswers201() {
    PresetDetail preset = preset();
    when(authorization.requirePermittedUser()).thenReturn(actor);
    when(service.publish(any(), any(), any())).thenReturn(preset);
    var localController = new EvaluationPresetController(service, authorization, readOnlyTeacher());
    var request = new PublishPresetRequest(
        "T", "D", "Ana", PresetVisibility.PRIVATE, null, UUID.randomUUID(), null);

    var response = localController.publish(request, UUID.randomUUID());

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    verify(service).publish(any(), eq(actor), any());
  }

  private PresetDetail preset() {
    return new PresetDetail(
        UUID.randomUUID(), "T", "D", actor.delegatedUserId(), "Ana", PresetVisibility.PUBLIC, null,
        new ObjectMapper().createObjectNode(), "", null, Instant.now());
  }
}
