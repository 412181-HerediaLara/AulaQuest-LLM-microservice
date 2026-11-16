package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.CalibrationBundleDtos.CreatedResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.CalibrationBundleDtos.ValidationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RubricAuthoringPermissions;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.CalibrationBundleDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.RubricBundleValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Bundle v1 o v2 del docente: validar sin guardar, y crear el borrador completo (rúbrica, golden set, skills y
 * calibración) como borrador. Solo personas docentes del curso con escritura; un token de servicio no entra.
 */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}")
public class CourseCalibrationBundleController {
  /** Cabecera de idempotencia, igual que las confirmaciones. */
  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
  /** Ruta de la pantalla de borradores, para el encabezado Location. */
  private static final String DRAFTS = "/api/llm/courses/";

  /** Identidad del llamador. */
  private final GoldenSetAuthorization authorization;
  /** Docente del curso con escritura. */
  private final CourseAuthorization courseAuthorization;
  /** Códigos extra de la escritura de rúbricas. */
  private final RubricAuthoringPermissions permissions;
  /** Creación del borrador. */
  private final CalibrationBundleDraftService drafts;

  /**
   * @param authorizationParam identidad del llamador
   * @param courseAuthorizationParam docente del curso
   * @param permissionsParam permisos de escritura de rúbricas
   * @param draftsParam creación del borrador desde el bundle
   */
  public CourseCalibrationBundleController(GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam, RubricAuthoringPermissions permissionsParam,
      CalibrationBundleDraftService draftsParam) {
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
    this.permissions = permissionsParam;
    this.drafts = draftsParam;
  }

  /**
   * Valida el bundle sin guardar nada. Un bundle inválido responde 200 con {@code valid=false}.
   *
   * @param courseId curso
   * @param requestId X-Request-Id
   * @param traceparent traza W3C
   * @param bundle bundle en JSON, v1 o v2
   * @return errores y avisos con su ruta
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/calibration-bundles:validate")
  public ResponseEntity<ValidationResponse> validate(@PathVariable UUID courseId,
      @RequestHeader(value = "X-Request-Id", required = false) String requestId,
      @RequestHeader(value = "traceparent", required = false) String traceparent,
      @RequestBody JsonNode bundle) {
    teacher(courseId);
    return ResponseEntity.ok(ValidationResponse.from(drafts.validate(bundle)));
  }

  /**
   * Crea, como borrador y en una transacción, la rúbrica, el golden set, las skills y el borrador de calibración.
   * La misma clave devuelve lo ya creado.
   *
   * @param courseId curso
   * @param idempotencyKey clave del pedido
   * @param requestId X-Request-Id
   * @param traceparent traza W3C
   * @param bundle bundle en JSON, v1 o v2
   * @return 201 con los ids creados y los avisos; 422 si el bundle es inválido
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/calibration-bundles")
  public ResponseEntity<CreatedResponse> create(@PathVariable UUID courseId,
      @RequestHeader(value = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
      @RequestHeader(value = "X-Request-Id", required = false) String requestId,
      @RequestHeader(value = "traceparent", required = false) String traceparent,
      @RequestBody JsonNode bundle) {
    CallerIdentity actor = teacher(courseId);
    if (idempotencyKey == null) {
      throw CatalogCodes.unprocessable("Falta la clave de idempotencia", IDEMPOTENCY_KEY,
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    var traced = new CallerIdentity(actor.serviceId(), actor.delegatedUserId(), requestId, traceparent, actor.user());
    try {
      var created = drafts.create(courseId, idempotencyKey, bundle, traced);
      return ResponseEntity.created(URI.create(DRAFTS + courseId + "/calibration-drafts/" + created.draftId()))
          .body(CreatedResponse.from(created));
    } catch (InvalidRubricBundleException invalid) {
      throw RubricAuthoringDtos.coded(invalid);
    }
  }

  private CallerIdentity teacher(UUID courseId) {
    CallerIdentity actor = authorization.requirePermittedUser();
    permissions.requireRubricAndGoldenSetWrite();
    courseAuthorization.requireCourseMutation(courseId, actor);
    return actor;
  }
}
