package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RubricAuthoringPermissions;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.CalibrationDraftReviewService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Edición, antes de calibrar, de los criterios y de los casos de un borrador de calibración. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/calibration-drafts/{draftId}/review")
public class CalibrationDraftReviewController {
  /** Permiso de escritura de calibración. */
  private static final String CALIBRATION_WRITE = "llm.calibration.write";
  /** Cabecera de correlación. */
  private static final String REQUEST_ID = "X-Request-Id";
  /** Cabecera de traza W3C. */
  private static final String TRACEPARENT = "traceparent";

  /** Identidad de la persona que llama. */
  private final GoldenSetAuthorization authorization;
  /** Pertenencia al curso. */
  private final CourseAuthorization courseAuthorization;
  /** Permisos de escritura de rúbricas y casos. */
  private final RubricAuthoringPermissions permissions;
  /** Edición del borrador. */
  private final CalibrationDraftReviewService review;

  /** @param authorizationParam identidad
   * @param courseAuthorizationParam pertenencia al curso
   * @param permissionsParam permisos de escritura
   * @param reviewParam edición del borrador */
  public CalibrationDraftReviewController(GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam, RubricAuthoringPermissions permissionsParam,
      CalibrationDraftReviewService reviewParam) {
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
    this.permissions = permissionsParam;
    this.review = reviewParam;
  }

  /** Guarda los criterios (nombre, descripción, peso y niveles; las claves no cambian).
   * @param courseId curso
   * @param draftId borrador
   * @param requestId X-Request-Id
   * @param traceparent traza W3C
   * @param request revisión que conoce el cliente y criterios
   * @return la revisión nueva; 422 con un error por campo, 409 si el borrador cambió o ya se calibró */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = CALIBRATION_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PutMapping("/rubric")
  public SavedResponse saveRubric(@PathVariable UUID courseId, @PathVariable UUID draftId,
      @RequestHeader(REQUEST_ID) String requestId,
      @RequestHeader(value = TRACEPARENT, required = false) String traceparent,
      @RequestBody RubricRequest request) {
    CallerIdentity actor = teacher(courseId, requestId, traceparent);
    try {
      return SavedResponse.from(review.saveRubric(courseId, draftId, request.revision(), request.dimensions(), actor));
    } catch (InvalidRubricBundleException invalid) {
      throw RubricAuthoringDtos.coded(invalid);
    }
  }

  /** Guarda un caso: la conversación, las notas y las justificaciones.
   * @param courseId curso
   * @param draftId borrador
   * @param caseId caso
   * @param requestId X-Request-Id
   * @param traceparent traza W3C
   * @param request revisión que conoce el cliente y contenido del caso
   * @return la revisión nueva; 422 con un error por campo, 409 si el borrador cambió o ya se calibró */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = CALIBRATION_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PutMapping("/cases/{caseId}")
  public SavedResponse saveCase(@PathVariable UUID courseId, @PathVariable UUID draftId, @PathVariable UUID caseId,
      @RequestHeader(REQUEST_ID) String requestId,
      @RequestHeader(value = TRACEPARENT, required = false) String traceparent,
      @RequestBody CaseRequest request) {
    CallerIdentity actor = teacher(courseId, requestId, traceparent);
    ObjectNode content = JsonNodeFactory.instance.objectNode();
    content.set("transcript", request.transcript());
    content.set("reference_scores", request.referenceScores());
    content.set("score_justifications", request.scoreJustifications());
    try {
      return SavedResponse.from(review.saveCase(courseId, draftId, caseId, request.revision(), content, actor));
    } catch (InvalidRubricBundleException invalid) {
      throw RubricAuthoringDtos.coded(invalid);
    }
  }

  private CallerIdentity teacher(UUID courseId, String requestId, String traceparent) {
    CallerIdentity actor = authorization.requirePermittedUser();
    permissions.requireRubricAndGoldenSetWrite();
    courseAuthorization.requireCourseMutation(courseId, actor);
    return new CallerIdentity(actor.serviceId(), actor.delegatedUserId(), requestId, traceparent, actor.user());
  }

  /** @param revision revisión del borrador que conoce el cliente
   * @param dimensions criterios con {@code key}, {@code name}, {@code description}, {@code weight} y {@code levels} */
  public record RubricRequest(@PositiveOrZero long revision, JsonNode dimensions) { }

  /** @param revision revisión del borrador que conoce el cliente
   * @param transcript turnos con {@code role} y {@code content}
   * @param referenceScores nota de 0 a 100 por criterio
   * @param scoreJustifications justificación por criterio */
  public record CaseRequest(@PositiveOrZero long revision, JsonNode transcript,
      @JsonProperty("reference_scores") JsonNode referenceScores,
      @JsonProperty("score_justifications") JsonNode scoreJustifications) { }

  /** @param revision revisión nueva del borrador
   * @param warnings avisos con su ruta */
  public record SavedResponse(long revision, List<Warning> warnings) {
    private static SavedResponse from(CalibrationDraftReviewService.Saved saved) {
      return new SavedResponse(saved.revision(), saved.warnings().stream().map(Warning::from).toList());
    }
  }

  /** @param path ruta del campo
   * @param code código estable
   * @param message texto para la persona */
  public record Warning(String path, String code, String message) {
    private static Warning from(BundleViolation violation) {
      return new Warning(violation.path(), violation.code(), violation.message());
    }
  }
}
