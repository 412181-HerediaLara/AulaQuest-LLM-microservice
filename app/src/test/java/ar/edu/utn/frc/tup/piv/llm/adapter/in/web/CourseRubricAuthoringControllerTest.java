package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.bundle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.DimensionRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RubricAuthoringPermissions;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringBlockedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringLockService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.ExternalBundleService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.RubricAuthoringProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.RubricBundleConfirmationService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

/** Armado simplificado de rúbrica del curso: solo personas docentes del curso. */
class CourseRubricAuthoringControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID KEY = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), null, null, true);
  private static final List<DimensionRequest> DIMS = List.of(
      new DimensionRequest("autonomia", "Autonomía", BigDecimal.valueOf(60), "Razona antes de pedir"),
      new DimensionRequest("claridad", "Claridad", BigDecimal.valueOf(40), "Explica con claridad"));

  private final RubricAuthoringProperties properties = new RubricAuthoringProperties();
  private final ExternalBundleService external = new ExternalBundleService(BundleFixtures.MAPPER, properties);
  private final RubricBundleConfirmationService confirmation = mock(RubricBundleConfirmationService.class);
  private final GoldenSetAuthorization auth = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final RubricAuthoringPermissions permissions = mock(RubricAuthoringPermissions.class);
  private final AuthoringLockService locks = mock(AuthoringLockService.class);
  private final CourseRubricAuthoringController controller = new CourseRubricAuthoringController(external,
      confirmation, locks, auth, courses, permissions);

  CourseRubricAuthoringControllerTest() {
    when(auth.requirePermittedUser()).thenReturn(ACTOR);
    when(locks.properties()).thenReturn(properties);
  }

  @Test
  void previewsTheUserPromptWithTheDefaultCaseCount() {
    var response = controller.promptPreview(COURSE, new RubricAuthoringDtos.PromptPreviewRequest(DIMS, null));

    assertThat(response.caseCount()).isEqualTo(3);
    assertThat(response.userPrompt()).contains("Autonomía").contains("Armá 3 casos");
    assertThat(response.templateVersion()).isEqualTo("user-prompt-template-v1");
    verify(courses).requireCourseMutation(COURSE, ACTOR);
  }

  @Test
  void rejectsBadDimensionsAndCaseCountsWith422() {
    var badWeights = List.of(DIMS.get(0));
    assertUnprocessable(() -> controller.promptPreview(COURSE,
        new RubricAuthoringDtos.PromptPreviewRequest(badWeights, null)));
    assertUnprocessable(() -> controller.promptPreview(COURSE, new RubricAuthoringDtos.PromptPreviewRequest(
        List.of(new DimensionRequest("Mal", "n", BigDecimal.TEN, "d")), null)));
    assertUnprocessable(() -> controller.promptPreview(COURSE, new RubricAuthoringDtos.PromptPreviewRequest(null, 3)));
    assertUnprocessable(() -> controller.promptPreview(COURSE, new RubricAuthoringDtos.PromptPreviewRequest(DIMS, 13)));
    assertUnprocessable(() -> controller.externalTemplate(COURSE,
        new RubricAuthoringDtos.ExternalTemplateRequest(DIMS, " ", 3)));
  }

  @Test
  void aTeacherOfAnotherCourseIsStoppedBeforeAnyWork() {
    doThrow(new CodedException("FORBIDDEN", "no")).when(courses).requireCourseMutation(COURSE, ACTOR);

    assertThatThrownBy(() -> controller.externalValidation(COURSE,
        new RubricAuthoringDtos.ExternalValidationRequest(DIMS, "{}"))).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller.confirm(COURSE, KEY, "r", null,
        new RubricAuthoringDtos.ConfirmationRequest("AI_ASSISTED", "n", "p", bundle(3), null, null)))
        .isInstanceOf(CodedException.class);
    verifyNoInteractions(confirmation, permissions);
  }

  @Test
  void buildsTheExternalTemplateAndValidatesThePaste() {
    var template = controller.externalTemplate(COURSE,
        new RubricAuthoringDtos.ExternalTemplateRequest(DIMS, "Evaluá autonomía", 5));
    assertThat(template.jsonTemplate().get("golden_cases")).hasSize(5);
    assertThat(template.schemaVersion()).isEqualTo(1);

    var valid = controller.externalValidation(COURSE,
        new RubricAuthoringDtos.ExternalValidationRequest(DIMS, bundle(3).toString()));
    assertThat(valid.valid()).isTrue();
    assertThat(valid.bundle()).isNotNull();

    var invalid = controller.externalValidation(COURSE,
        new RubricAuthoringDtos.ExternalValidationRequest(DIMS, "nada"));
    assertThat(invalid.valid()).isFalse();
    assertThat(invalid.errors()).extracting(RubricAuthoringDtos.ErrorItem::path).containsExactly("$");
  }

  @Test
  void thePickedModelTravelsToTheConfirmation() {
    UUID model = UUID.randomUUID();
    when(confirmation.confirm(any(), any(), any())).thenReturn(new RubricBundleConfirmationService.Confirmed(
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "QUEUED"));

    controller.confirm(COURSE, KEY, "req-1", "00-abc-01",
        new RubricAuthoringDtos.ConfirmationRequest("AI_ASSISTED", "n", "p", bundle(3), null, model));

    verify(confirmation).confirm(any(RubricBundleConfirmationService.Confirmation.class), eq(model),
        any(CallerIdentity.class));
  }

  @Test
  void confirmsWithTraceAndReturns201() {
    when(confirmation.confirm(any(), any(), any())).thenReturn(new RubricBundleConfirmationService.Confirmed(
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "QUEUED"));

    var response = controller.confirm(COURSE, KEY, "req-1", "00-abc-01",
        new RubricAuthoringDtos.ConfirmationRequest("AI_ASSISTED", "n", "p", bundle(3), null, null));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(response.getBody().state()).isEqualTo("QUEUED");
    assertThat(response.getBody().links().get("calibration_run")).endsWith(response.getBody().calibrationRunId()
        .toString());
    var actor = ArgumentCaptor.forClass(CallerIdentity.class);
    var request = ArgumentCaptor.forClass(RubricBundleConfirmationService.Confirmation.class);
    verify(confirmation).confirm(request.capture(), eq((java.util.UUID) null), actor.capture());
    assertThat(actor.getValue().requestId()).isEqualTo("req-1");
    assertThat(actor.getValue().traceparent()).isEqualTo("00-abc-01");
    assertThat(request.getValue().idempotencyKey()).isEqualTo(KEY);
    verify(permissions).requireRubricAndGoldenSetWrite();
  }

  @Test
  void confirmingNeedsAnIdempotencyKeyAndTheOtherWriteCodes() {
    assertUnprocessable(() -> controller.confirm(COURSE, null, "r", null,
        new RubricAuthoringDtos.ConfirmationRequest("AI_ASSISTED", "n", "p", bundle(3), null, null)));
    doThrow(new PermissionDeniedException()).when(permissions).requireRubricAndGoldenSetWrite();
    assertThatThrownBy(() -> controller.confirm(COURSE, KEY, "r", null,
        new RubricAuthoringDtos.ConfirmationRequest("AI_ASSISTED", "n", "p", bundle(3), null, null)))
        .isInstanceOf(PermissionDeniedException.class);
    verifyNoInteractions(confirmation);
  }

  @Test
  void aBlockedTeacherCannotConfirmAnAssistedBundleButCanConfirmAnExternalOne() {
    when(confirmation.confirm(any(), any(), any())).thenThrow(new AuthoringBlockedException(java.time.Instant.now(), 60))
        .thenReturn(new RubricBundleConfirmationService.Confirmed(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "QUEUED"));

    assertThatThrownBy(() -> controller.confirm(COURSE, KEY, "r", null,
        new RubricAuthoringDtos.ConfirmationRequest("AI_ASSISTED", "n", "p", bundle(3), null, null)))
        .isInstanceOf(AuthoringBlockedException.class);
    assertThat(controller.confirm(COURSE, KEY, "r", null,
        new RubricAuthoringDtos.ConfirmationRequest("EXTERNAL_AI", "n", "p", bundle(3), null, null)).getStatusCode())
        .isEqualTo(HttpStatus.CREATED);
  }

  @Test
  void anInvalidBundleBecomes422WithAnErrorPerPath() {
    when(confirmation.confirm(any(), any(), any())).thenThrow(new InvalidRubricBundleException(
        InvalidRubricBundleException.SCHEMA_UNSUPPORTED, List.of(new BundleViolation("schema_version", "X", "m"))));

    assertThatThrownBy(() -> controller.confirm(COURSE, KEY, "r", null,
        new RubricAuthoringDtos.ConfirmationRequest("AI_ASSISTED", "n", "p", bundle(3), null, null)))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.code()).isEqualTo("RUBRIC_BUNDLE_SCHEMA_UNSUPPORTED");
          assertThat(e.errors()).singleElement().satisfies(err -> assertThat(err).containsEntry("field",
              "schema_version"));
          assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        });
  }

  private static void assertUnprocessable(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
    assertThatThrownBy(call).isInstanceOfSatisfying(CodedException.class,
        e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
  }
}
