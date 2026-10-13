package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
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
    when(authorization.require()).thenReturn(actor);
    when(service.findAvailable(actor, "java", 0, 20)).thenReturn(page);

    assertThat(controller.list("java", 0, 20)).isEqualTo(PresetPageResponse.from(page));
  }

  @Test
  void getResolvesTheCallerAndDelegates() {
    PresetDetail preset = preset();
    when(authorization.require()).thenReturn(actor);
    when(service.findById(preset.id(), actor)).thenReturn(preset);

    assertThat(controller.get(preset.id())).isEqualTo(PresetDetailResponse.from(preset));
  }

  @Test
  void publishMapsTheRequestAndAnswers201WithLocation() {
    PresetDetail preset = preset();
    UUID key = UUID.randomUUID();
    UUID rubric = UUID.randomUUID();
    UUID goldenSet = UUID.randomUUID();
    when(authorization.require()).thenReturn(actor);
    when(service.publish(any(), any(), any())).thenReturn(preset);

    var response =
        controller.publish(
            new PublishPresetRequest("T", "D", "Ana", PresetVisibility.PRIVATE, rubric, goldenSet), key);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(response.getHeaders().getLocation())
        .hasToString("/api/llm/evaluation-presets/" + preset.id());
    assertThat(response.getBody()).isEqualTo(PresetDetailResponse.from(preset));
    ArgumentCaptor<PublishPresetCommand> command = ArgumentCaptor.forClass(PublishPresetCommand.class);
    verify(service).publish(command.capture(), any(), any());
    assertThat(command.getValue())
        .isEqualTo(new PublishPresetCommand("T", "D", "Ana", PresetVisibility.PRIVATE, rubric, goldenSet));
  }

  @Test
  void cloneRequiresATeacherOfTheTargetCourseAndAnswers201() {
    UUID presetId = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    var cloned = new ClonedRubric(UUID.randomUUID(), UUID.randomUUID(), 1, "T", "DRAFT", 1, "MODULAR_CUSTOM", "", List.of());
    when(authorization.require()).thenReturn(actor);
    when(service.clonePresetToCourse(presetId, course, actor, key)).thenReturn(cloned);

    var response = controller.cloneToCourse(presetId, course, key);

    verify(courseAuthorization).requireTeacher(course, actor);
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(response.getHeaders().getLocation())
        .hasToString("/api/llm/courses/" + course + "/rubrics/" + cloned.id());
    assertThat(response.getBody()).isEqualTo(ClonedRubricResponse.from(cloned));
  }

  @Test
  void cloneByANonTeacherIsRejectedBeforeTouchingTheService() {
    UUID course = UUID.randomUUID();
    when(authorization.require()).thenReturn(actor);
    doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
        .when(courseAuthorization)
        .requireTeacher(course, actor);

    assertThatThrownBy(() -> controller.cloneToCourse(UUID.randomUUID(), course, UUID.randomUUID()))
        .isInstanceOf(ResponseStatusException.class);
    verifyNoInteractions(service);
  }

  private PresetDetail preset() {
    return new PresetDetail(
        UUID.randomUUID(), "T", "D", actor.delegatedUserId(), "Ana", PresetVisibility.PUBLIC,
        new ObjectMapper().createObjectNode(), "", null, Instant.now());
  }
}
