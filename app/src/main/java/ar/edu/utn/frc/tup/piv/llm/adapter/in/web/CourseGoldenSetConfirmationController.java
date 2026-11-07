package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.GoldenSetConfirmationRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.GoldenSetConfirmationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RubricAuthoringPermissions;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.DetailedPromptEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.GoldenSetConfirmationService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Casos de prueba nuevos para una rúbrica publicada del curso, que se
 * calibran enseguida. Solo personas docentes del curso. */
@RestController
@DetailedPromptEnabled
@RequestMapping("${app.api.private-path}/courses/{courseId}/rubric-packs/{versionId}/golden-set-confirmations")
public class CourseGoldenSetConfirmationController {
  /** Cabecera de idempotencia. */
  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";

  /** Confirmación de los casos. */
  private final GoldenSetConfirmationService confirmation;
  /** Identidad del llamador. */
  private final GoldenSetAuthorization authorization;
  /** Docente del curso con escritura. */
  private final CourseAuthorization courseAuthorization;
  /** Códigos extra de la confirmación. */
  private final RubricAuthoringPermissions permissions;

  /** Crea el controlador.
   * @param confirmationParam confirmación de los casos
   * @param authorizationParam identidad del llamador
   * @param courseAuthorizationParam docente del curso
   * @param permissionsParam códigos extra de la confirmación */
  public CourseGoldenSetConfirmationController(GoldenSetConfirmationService confirmationParam,
      GoldenSetAuthorization authorizationParam, CourseAuthorization courseAuthorizationParam,
      RubricAuthoringPermissions permissionsParam) {
    this.confirmation = confirmationParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
    this.permissions = permissionsParam;
  }

  /** Publica los casos para el pack y lanza su calibración.
   * @param courseId curso
   * @param versionId pack publicado
   * @param headers Idempotency-Key obligatoria, X-Request-Id y traceparent
   * @param request origen, nombre y casos
   * @return 201 con el golden set y la corrida */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping
  public ResponseEntity<GoldenSetConfirmationResponse> confirm(@PathVariable UUID courseId,
      @PathVariable UUID versionId, HttpServletRequest headers,
      @RequestBody GoldenSetConfirmationRequest request) {
    CallerIdentity actor = authorization.requirePermittedUser();
    courseAuthorization.requireCourseMutation(courseId, actor);
    permissions.requireRubricAndGoldenSetWrite();
    UUID idempotencyKey = idempotencyKey(headers.getHeader(IDEMPOTENCY_KEY));
    var traced = new CallerIdentity(actor.serviceId(), actor.delegatedUserId(), headers.getHeader("X-Request-Id"),
        headers.getHeader("traceparent"), actor.user());
    try {
      var done = confirmation.confirm(new GoldenSetConfirmationService.Confirmation(courseId, versionId,
          request.origin(), request.name(), request.goldenCases(), idempotencyKey), request.deploymentId(), traced);
      String run = "/api/llm/courses/" + courseId + "/calibration-runs/" + done.calibrationRunId();
      return ResponseEntity.created(URI.create(run)).body(new GoldenSetConfirmationResponse(
          done.goldenSetVersionId(), done.calibrationRunId(), done.state(), Map.of("calibration_run", run)));
    } catch (InvalidRubricBundleException invalid) {
      throw RubricAuthoringDtos.coded(invalid);
    }
  }

  private static UUID idempotencyKey(String value) {
    if (value == null || value.isBlank()) {
      throw CatalogCodes.unprocessable("Falta la clave de idempotencia", IDEMPOTENCY_KEY,
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    try {
      return UUID.fromString(value.trim());
    } catch (IllegalArgumentException invalid) {
      throw CatalogCodes.unprocessable("La clave de idempotencia debe ser un UUID", IDEMPOTENCY_KEY,
          CatalogCodes.VALIDATION_INVALID_FORMAT, Map.of(), invalid);
    }
  }
}
