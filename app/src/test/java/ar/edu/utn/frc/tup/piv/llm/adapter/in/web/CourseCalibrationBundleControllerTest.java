package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.bundle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.CalibrationBundleDtos.CreatedResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.CalibrationBundleDtos.ValidationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RubricAuthoringPermissions;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleSkillSupport;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.CalibrationBundleDraftService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleTarget;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/**
 * Cables de los bundles del curso. Validar usa el validador real (no toca colaboradores) y siempre responde 200;
 * crear usa el servicio mockeado y responde 201, o 422 sin guardar nada.
 */
class CourseCalibrationBundleControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID KEY = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), null, null, true);

  private final GoldenSetAuthorization auth = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final RubricAuthoringPermissions permissions = mock(RubricAuthoringPermissions.class);
  private final CalibrationBundleDraftService drafts = mock(CalibrationBundleDraftService.class);
  private final CourseCalibrationBundleController controller =
      new CourseCalibrationBundleController(auth, courses, permissions, drafts);
  /** Sin colaboradores: validar no los usa. */
  private final CourseCalibrationBundleController validating = new CourseCalibrationBundleController(auth,
      courses, permissions, new CalibrationBundleDraftService(null, null, null, null, null,
          new BundleSkillSupport(null, null, null, null, null)));

  private static org.springframework.util.MultiValueMap<String, String> headers(UUID key, String requestId, String traceparent) {
    var headers = new org.springframework.http.HttpHeaders();
    if (key != null) {
      headers.add("Idempotency-Key", key.toString());
    }
    if (requestId != null) {
      headers.add("X-Request-Id", requestId);
    }
    if (traceparent != null) {
      headers.add("traceparent", traceparent);
    }
    return headers;
  }

  CourseCalibrationBundleControllerTest() {
    when(auth.requirePermittedUser()).thenReturn(ACTOR);
  }

  @Test
  void validateAnswersOkWithTheErrorsAndPathsOfAnInvalidBundle() {
    ObjectNode broken = bundle(3);
    broken.put("schema_version", 7);

    var response = validating.validate(COURSE, null, null, broken);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    ValidationResponse body = response.getBody();
    assertThat(body.valid()).isFalse();
    assertThat(body.errors()).isNotEmpty();
    assertThat(body.errors().get(0).path()).isEqualTo("/schema_version");
    assertThat(body.errors().get(0).message()).isNotBlank();
    verify(courses).requireCourseMutation(COURSE, ACTOR);
  }

  @Test
  void validateAnswersOkWithValidTrueForAValidV1Bundle() {
    ValidationResponse body = validating.validate(COURSE, null, null, bundle(3)).getBody();

    assertThat(body.valid()).isTrue();
    assertThat(body.errors()).isEmpty();
  }

  @Test
  void createWithoutIdempotencyKeyIsUnprocessableAndCreatesNothing() {
    assertThatThrownBy(() -> controller.create(COURSE, headers(null, null, null), null, null, bundle(3)))
        .isInstanceOf(CodedException.class);
    verifyNoInteractions(drafts);
  }

  @Test
  void createWithAnInvalidBundleIsUnprocessableWithTheErrorsOfTheBundle() {
    when(drafts.create(any(), any(), any(), any(), any()))
        .thenThrow(new InvalidRubricBundleException(InvalidRubricBundleException.INVALID,
            List.of(new BundleViolation("/dimensions/0/weight", "WEIGHT_SUM", "Los pesos suman 90"))));

    assertThatThrownBy(() -> controller.create(COURSE, headers(KEY, "req-2", null), null, null, bundle(3)))
        .isInstanceOf(CodedException.class);
  }

  @Test
  void createAnswersCreatedWithTheDraftAndItsLocation() {
    UUID draftId = UUID.randomUUID();
    UUID rubric = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    var created = new CalibrationBundleDraftService.Created(draftId, rubric, golden, List.of(),
        List.of(new BundleViolation("/teacher_prompt", "TRUNCATED", "Se recortó")), null);
    when(drafts.create(any(), any(), any(), any(), any())).thenReturn(created);

    var response = controller.create(COURSE, headers(KEY, "req-3", "00-trace"), null, null, bundle(3));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(response.getHeaders().getLocation().toString())
        .isEqualTo("/api/llm/courses/" + COURSE + "/calibration-drafts/" + draftId);
    CreatedResponse body = response.getBody();
    assertThat(body.draftId()).isEqualTo(draftId);
    assertThat(body.rubricVersionId()).isEqualTo(rubric);
    assertThat(body.goldenSetVersionId()).isEqualTo(golden);
    assertThat(body.warnings()).singleElement()
        .satisfies(issue -> assertThat(issue.path()).isEqualTo("/teacher_prompt"));
  }

  @Test
  void createAnswersCreatedWhenTheGatewaySendsTheHeadersInLowercase() {
    var created = new CalibrationBundleDraftService.Created(UUID.randomUUID(), UUID.randomUUID(),
        UUID.randomUUID(), List.of(), List.of(), null);
    when(drafts.create(any(), any(), any(), any(), any())).thenReturn(created);
    // Mapa sensible a mayúsculas, como el que entrega el gateway: HttpHeaders las ignoraría y no reproduce el 422.
    var lowercase = new org.springframework.util.LinkedMultiValueMap<String, String>();
    lowercase.add("idempotency-key", KEY.toString());
    lowercase.add("x-request-id", "req-lower");
    lowercase.add("traceparent", "00-trace");

    var response = controller.create(COURSE, lowercase, null, null, bundle(3));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    verify(drafts).create(any(), org.mockito.ArgumentMatchers.eq(KEY), any(), any(),
        org.mockito.ArgumentMatchers.argThat(c -> "req-lower".equals(c.requestId())));
  }

  @Test
  void createWithoutCourseWritePermissionIsRejectedBeforeCreatingAnything() {
    doThrow(new PermissionDeniedException()).when(courses).requireCourseMutation(any(), any());

    assertThatThrownBy(() -> controller.create(COURSE, headers(KEY, "req-4", null), null, null, bundle(3)))
        .isInstanceOf(PermissionDeniedException.class);
    verifyNoInteractions(drafts);
  }

  @Test
  void createPassesTheChosenChallengeAsTheTargetOfTheBundle() {
    UUID challenge = UUID.randomUUID();
    when(drafts.create(any(), any(), any(), any(), any())).thenReturn(new CalibrationBundleDraftService.Created(
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), List.of(), List.of(), challenge));

    controller.create(COURSE, headers(KEY, "req-5", null), challenge, null, bundle(3));

    verify(drafts).create(eq(COURSE), eq(KEY), any(), eq(BundleTarget.challenge(challenge)), any());
  }

  @Test
  void createWithKindCourseMeansTheWholeCourseAndWithoutBothTheFileDecides() {
    when(drafts.create(any(), any(), any(), any(), any())).thenReturn(new CalibrationBundleDraftService.Created(
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), List.of(), List.of(), null));

    controller.create(COURSE, headers(KEY, "req-6", null), null, BundleKind.COURSE, bundle(3));
    controller.create(COURSE, headers(KEY, "req-7", null), null, null, bundle(3));

    verify(drafts).create(eq(COURSE), eq(KEY), any(), eq(BundleTarget.course()), any());
    verify(drafts).create(eq(COURSE), eq(KEY), any(), isNull(), any());
  }

  @Test
  void aChallengeTogetherWithKindCourseOrKindChallengeWithoutChallengeIsUnprocessable() {
    assertThatThrownBy(() -> controller.create(COURSE, headers(KEY, "req-8", null), UUID.randomUUID(),
        BundleKind.COURSE, bundle(3))).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller.create(COURSE, headers(KEY, "req-9", null), null, BundleKind.CHALLENGE,
        bundle(3))).isInstanceOf(CodedException.class);
    verifyNoInteractions(drafts);
  }

  @Test
  void validateAnswersTheTargetMismatchWithTheIdsOfBothDestinations() {
    UUID chosen = UUID.randomUUID();

    var body = validating.validate(COURSE, chosen, null, bundle(3)).getBody();

    assertThat(body.valid()).isFalse();
    assertThat(body.errors()).extracting(issue -> issue.code()).containsExactly("BUNDLE_TARGET_MISMATCH");
    assertThat(body.errors().get(0).params()).containsEntry("target_challenge_id", chosen.toString());
  }
}
