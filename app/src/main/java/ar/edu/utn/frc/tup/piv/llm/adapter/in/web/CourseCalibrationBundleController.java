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
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleTarget;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Bundle v1 o v2 del docente: validar sin guardar, o crear el borrador
 * completo (rúbrica, golden set, skills y calibración). Solo docentes del
 * curso con escritura; un token de servicio no entra.
 */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}")
public class CourseCalibrationBundleController {
  /** Cabecera de idempotencia, igual que las confirmaciones. */
  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
  /** Forma canónica de un UUID. */
  private static final java.util.regex.Pattern UUID_TEXT = java.util.regex.Pattern.compile(
      "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
  /** Parámetro con el desafío que el docente eligió calibrar. */
  private static final String CHALLENGE_ID = "challenge_id";
  /** Parámetro con el tipo de destino elegido. */
  private static final String KIND = "kind";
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

  /** Valida el bundle sin guardar.
   * @param courseId curso
   * @param challengeId desafío elegido (opcional)
   * @param kind {@code COURSE} si eligió el curso entero (opcional)
   * @param bundle bundle JSON, v1 o v2
   * @return errores y avisos */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/calibration-bundles:validate")
  public ResponseEntity<ValidationResponse> validate(@PathVariable UUID courseId,
      @RequestParam(value = CHALLENGE_ID, required = false) UUID challengeId,
      @RequestParam(value = KIND, required = false) BundleKind kind,
      @RequestBody JsonNode bundle) {
    teacher(courseId);
    return ResponseEntity.ok(ValidationResponse.from(
        drafts.validate(courseId, bundle, target(challengeId, kind))));
  }

  /** @param courseId curso
   * @param headers Idempotency-Key, X-Request-Id y traceparent
   * @param challengeId desafío elegido (opcional)
   * @param kind {@code COURSE} si eligió el curso entero (opcional)
   * @param bundle bundle JSON, v1 o v2
   * @return 201 con los ids y avisos */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/calibration-bundles")
  public ResponseEntity<CreatedResponse> create(@PathVariable UUID courseId,
      @RequestHeader MultiValueMap<String, String> headers,
      @RequestParam(value = CHALLENGE_ID, required = false) UUID challengeId,
      @RequestParam(value = KIND, required = false) BundleKind kind,
      @RequestBody JsonNode bundle) {
    CallerIdentity actor = teacher(courseId);
    BundleTarget target = target(challengeId, kind);
    UUID idempotencyKey = idempotencyKey(headers);
    var traced = new CallerIdentity(actor.serviceId(), actor.delegatedUserId(), header(headers, "X-Request-Id"),
        header(headers, "traceparent"), actor.user());
    try {
      var created = drafts.create(courseId, idempotencyKey, bundle, target, traced);
      return ResponseEntity.created(URI.create(DRAFTS + courseId + "/calibration-drafts/" + created.draftId()))
          .body(CreatedResponse.from(created));
    } catch (InvalidRubricBundleException invalid) {
      throw RubricAuthoringDtos.coded(invalid);
    }
  }

  // Los nombres de encabezado HTTP no distinguen mayúsculas (RFC 9110): el gateway
  // los reenvía en minúsculas, así que se buscan sin importar la grafía.
  private static String header(MultiValueMap<String, String> headers, String name) {
    for (Map.Entry<String, java.util.List<String>> entry : headers.entrySet()) {
      if (entry.getKey().equalsIgnoreCase(name) && !entry.getValue().isEmpty()) {
        return entry.getValue().get(0);
      }
    }
    return null;
  }

  private static UUID idempotencyKey(MultiValueMap<String, String> headers) {
    String raw = header(headers, IDEMPOTENCY_KEY);
    if (raw == null || !UUID_TEXT.matcher(raw.trim()).matches()) {
      throw CatalogCodes.unprocessable("Falta la clave de idempotencia", IDEMPOTENCY_KEY,
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    return UUID.fromString(raw.trim());
  }

  // Lo que el docente eligió en la plataforma; sin nada elegido, el archivo decide.
  private static BundleTarget target(UUID challengeId, BundleKind kind) {
    if (challengeId != null) {
      if (kind == BundleKind.COURSE) {
        throw CatalogCodes.unprocessable("Elegí un desafío o el curso entero, no los dos", KIND,
            CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
      }
      return BundleTarget.challenge(challengeId);
    }
    if (kind == BundleKind.CHALLENGE) {
      throw CatalogCodes.unprocessable("Falta challenge_id con kind CHALLENGE", CHALLENGE_ID,
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    return kind == null ? null : BundleTarget.course();
  }

  private CallerIdentity teacher(UUID courseId) {
    CallerIdentity actor = authorization.requirePermittedUser();
    permissions.requireRubricAndGoldenSetWrite();
    courseAuthorization.requireCourseMutation(courseId, actor);
    return actor;
  }
}
