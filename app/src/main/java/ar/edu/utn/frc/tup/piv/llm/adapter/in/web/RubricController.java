package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.RubricInputRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.RubricPublicationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.RubricVersionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.IdempotentDraftCreation;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricPublicationService;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** CRUD, versionado y publicación de rúbricas de evaluación del curso. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/rubrics")
public class RubricController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";


  /** Authorization rule for these endpoints. */
  private static final String AUTHZ_PERMISSION_LLM_RUBRIC_WRITE = "llm.rubric.write";
  /** Longitud máxima aceptada para el nombre de una rúbrica. */
  private static final int MAX_NAME_LENGTH = 160;

  /** Espacio de nombres de las claves de idempotencia de "Versión siguiente". */
  private static final String NEXT_VERSION_OPERATION = "course-rubric-next-version";

  /** Publica versiones de rúbrica como vigentes. */
  private final RubricPublicationService publicationService;

  /** Orquesta el ciclo de vida de los borradores de rúbrica. */
  private final RubricDraftService draftService;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;

  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courseAuthorization;

  /** Crea el borrador una sola vez por Idempotency-Key. */
  private final IdempotentDraftCreation idempotentDrafts;

  /** @param publicationServiceParam servicio de publicación de rúbricas.
   * @param draftServiceParam servicio de borradores de rúbrica.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre
   * @param idempotentDraftsParam creación única por Idempotency-Key. */
  public RubricController(
      RubricPublicationService publicationServiceParam,
      RubricDraftService draftServiceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam,
      IdempotentDraftCreation idempotentDraftsParam) {
    this.publicationService = publicationServiceParam;
    this.draftService = draftServiceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
    this.idempotentDrafts = idempotentDraftsParam;
  }

  /** Lista las versiones de rúbrica del curso.
   * @param courseId curso a consultar.
   * @return página con las versiones de rúbrica. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping
  public RubricPage list(@PathVariable UUID courseId) {
    authorize(courseId);
    return new RubricPage(
        draftService.listDetails(courseId).stream().map(RubricVersionResponse::from).toList());
  }

  /** Obtiene una versión puntual de rúbrica del curso.
   * @param courseId curso propietario de la rúbrica.
   * @param versionId versión a consultar.
   * @return la versión solicitada. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/{versionId}")
  public RubricVersionResponse get(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId) {
    authorize(courseId);
    return RubricVersionResponse.from(draftService.detail(courseId, versionId));
  }

  /** Crea un borrador de rúbrica del curso a partir de una plantilla
   * institucional.
   * @param courseId curso propietario de la rúbrica.
   * @param input plantilla base y nombre de la nueva rúbrica.
   * @return 201 Created con el borrador creado. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RUBRIC_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping
  public ResponseEntity<RubricVersionResponse> create(
      @PathVariable UUID courseId,
      @Valid @RequestBody CreateFromTemplateRequest input) {
    var actor = authorizeMutation(courseId);
    var created =
        draftService.createFromTemplate(courseId, input.templateVersionId(), input.name(), actor);
    return ResponseEntity.created(
            java.net.URI.create("/api/llm/courses/" + courseId + "/rubrics/" + created.id()))
        .body(RubricVersionResponse.from(created));
  }

  /** @param templateVersionId plantilla institucional base de la rúbrica.
   * @param name nombre de la nueva rúbrica. */
  public record CreateFromTemplateRequest(
      @NotNull @JsonProperty("template_version_id") UUID templateVersionId,
      @NotBlank @Size(max = MAX_NAME_LENGTH) String name) { }

  /** @param courseId curso propietario de la rúbrica.
   * @param versionId versión a modificar.
   * @param revision revisión esperada (control de concurrencia optimista
   * @param input contenido actualizado de la rúbrica.
   * @return la versión de rúbrica actualizada. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RUBRIC_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PatchMapping("/{versionId}")
  public RubricVersionResponse autosave(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId,
      @RequestHeader("If-Match") long revision,
      @Valid @RequestBody RubricInputRequest input) {
    var actor = authorizeMutation(courseId);
    return RubricVersionResponse.from(
        draftService.autosave(courseId, versionId, revision, input.toCommand(), actor));
  }

  // Con Idempotency-Key, repetir el pedido (un reintento del front tras perder
  // la
  // respuesta) devuelve el mismo borrador, en su estado actual, en lugar de
  // crear
  // otro; sin el header se comporta como antes.
  /** Crea un nuevo borrador de rúbrica a partir de una versión publicada.
   * @param courseId curso propietario de la rúbrica.
   * @param versionId versión publicada de la que se parte.
   * @param idempotencyKey clave del pedido, opcional.
   * @return 201 Created con el nuevo borrador. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RUBRIC_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{versionId}/next-version")
  public ResponseEntity<RubricVersionResponse> createNextVersion(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId,
      @RequestHeader(name = "Idempotency-Key", required = false) UUID idempotencyKey) {
    var actor = authorizeMutation(courseId);
    var body = idempotencyKey == null
        ? RubricVersionResponse.from(draftService.createNextVersion(courseId, versionId, actor))
        : createNextVersionOnce(courseId, versionId, idempotencyKey, actor);
    return ResponseEntity.created(
            java.net.URI.create("/api/llm/courses/" + courseId + "/rubrics/" + body.id()))
        .body(body);
  }

  private RubricVersionResponse createNextVersionOnce(
      UUID courseId, UUID versionId, UUID idempotencyKey, CallerIdentity actor) {
    return idempotentDrafts.createOnce(
        new IdempotentDraftCreation.Request(NEXT_VERSION_OPERATION, actor, idempotencyKey,
            IdempotentDraftCreation.fingerprint(courseId, versionId)),
        draftId -> currentDraft(courseId, draftId),
        () -> RubricVersionResponse.from(
            draftService.createNextVersion(courseId, versionId, actor)),
        RubricVersionResponse::id);
  }

  private Optional<RubricVersionResponse> currentDraft(UUID courseId, UUID draftId) {
    try {
      return Optional.of(RubricVersionResponse.from(draftService.get(courseId, draftId)));
    } catch (ResourceNotFoundException deleted) {
      return Optional.empty();
    }
  }

  /** Publica una versión de rúbrica del curso como la vigente.
   * @param courseId curso propietario de la rúbrica.
   * @param versionId versión a publicar.
   * @return 200 con el aviso de recalibración; no expira la calibración vigente. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RUBRIC_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{versionId}/publish")
  public ResponseEntity<RubricPublicationResponse> publish(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId) {
    var actor = authorizeMutation(courseId);
    return ResponseEntity.ok(RubricPublicationResponse.from(publicationService.publish(courseId, versionId, actor)));
  }

  private CallerIdentity authorize(
      UUID courseId) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseTeacher(courseId, actor);
    return actor;
  }

  private CallerIdentity authorizeMutation(
      UUID courseId) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    return actor;
  }

  /** @param items versiones de rúbrica del curso. */
  public record RubricPage(List<RubricVersionResponse> items) { }
}
