package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.bundle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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

  CourseCalibrationBundleControllerTest() {
    when(auth.requirePermittedUser()).thenReturn(ACTOR);
  }

  @Test
  void validateAnswersOkWithTheErrorsAndPathsOfAnInvalidBundle() {
    ObjectNode broken = bundle(3);
    broken.put("schema_version", 7);

    var response = validating.validate(COURSE, "req-1", null, broken);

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
    assertThatThrownBy(() -> controller.create(COURSE, null, null, null, bundle(3)))
        .isInstanceOf(CodedException.class);
    verifyNoInteractions(drafts);
  }

  @Test
  void createWithAnInvalidBundleIsUnprocessableWithTheErrorsOfTheBundle() {
    when(drafts.create(any(), any(), any(), any()))
        .thenThrow(new InvalidRubricBundleException(InvalidRubricBundleException.INVALID,
            List.of(new BundleViolation("/dimensions/0/weight", "WEIGHT_SUM", "Los pesos suman 90"))));

    assertThatThrownBy(() -> controller.create(COURSE, KEY, "req-2", null, bundle(3)))
        .isInstanceOf(CodedException.class);
  }

  @Test
  void createAnswersCreatedWithTheDraftAndItsLocation() {
    UUID draftId = UUID.randomUUID();
    UUID rubric = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    var created = new CalibrationBundleDraftService.Created(draftId, rubric, golden, List.of(),
        List.of(new BundleViolation("/teacher_prompt", "TRUNCATED", "Se recortó")), null);
    when(drafts.create(any(), any(), any(), any())).thenReturn(created);

    var response = controller.create(COURSE, KEY, "req-3", "00-trace", bundle(3));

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
  void createWithoutCourseWritePermissionIsRejectedBeforeCreatingAnything() {
    doThrow(new PermissionDeniedException()).when(courses).requireCourseMutation(any(), any());

    assertThatThrownBy(() -> controller.create(COURSE, KEY, "req-4", null, bundle(3)))
        .isInstanceOf(PermissionDeniedException.class);
    verifyNoInteractions(drafts);
  }
}
