package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.GoldenSetPublicationResponse;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.CourseGoldenSetVersionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.CourseGoldenSetViewResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.GoldenSetCaseInputRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.GoldenSetCaseSummaryResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.GoldenSetDetailResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.GoldenSetDetailsBatchRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.GoldenSetDetailsBatchResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.IdempotentDraftCreation;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.BaseGoldenSetVersion;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * CRUD del golden-set de un curso y sus casos.
 */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/golden-sets")
public class CourseGoldenSetController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";


  /**
   * Authorization rule for these endpoints.
   */
  private static final String AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE = "llm.golden-set.write";
  /**
   * Prefijo de ruta común a las URIs `Location` que devuelve este controller.
   */
  private static final String COURSES_PATH = "/api/llm/courses/";

  /**
   * Segmento de ruta de golden sets, usado al armar URIs `Location`.
   */
  private static final String GOLDEN_SETS_SEGMENT = "/golden-sets/";

  /**
   * Espacio de nombres de las claves de idempotencia de "Versión siguiente".
   */
  private static final String NEXT_VERSION_OPERATION = "course-golden-set-next-version";

  /**
   * Orquesta el ciclo de vida de los golden sets por curso.
   */
  private final CourseGoldenSetService service;

  /**
   * Resuelve la identidad del llamador a partir de las cabeceras.
   */
  private final GoldenSetAuthorization authorization;

  /**
   * Verifica que el llamador sea docente del curso.
   */
  private final CourseAuthorization courseAuthorization;

  /**
   * Crea el borrador una sola vez por Idempotency-Key.
   */
  private final IdempotentDraftCreation idempotentDrafts;

  /** @param serviceParam servicio de golden sets del curso.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre
   * @param idempotentDraftsParam creación única por Idempotency-Key. */
  public CourseGoldenSetController(
      CourseGoldenSetService serviceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam,
      IdempotentDraftCreation idempotentDraftsParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
    this.idempotentDrafts = idempotentDraftsParam;
  }

  /** Copia una versión base publicada del golden set institucional como
   * del curso.
   * @param courseId curso propietario de la copia.
   * @param baseVersionId versión base institucional a copiar.
   * @return 201 Created con el borrador copiado. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/copy-from-base/{baseVersionId}")
  public ResponseEntity<CourseGoldenSetVersionResponse> copyFromBase(
      @PathVariable UUID courseId,
      @PathVariable UUID baseVersionId) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    var copy = service.copyFromPublishedBase(courseId, baseVersionId, actor);
    return ResponseEntity.created(
            URI.create(COURSES_PATH + courseId + GOLDEN_SETS_SEGMENT + copy.id()))
        .body(CourseGoldenSetVersionResponse.from(copy));
  }

  /**
   * Lista las versiones publicadas del Golden Set base que el curso puede
   * copiar con {@code copy-from-base}.
   * @param courseId curso desde el que se consulta.
   * @return página con las versiones base publicadas.
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.golden-set.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/base-versions")
  public BaseVersionPage baseVersions(@PathVariable UUID courseId) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseTeacher(courseId, actor);
    return new BaseVersionPage(
        service.listBaseVersions(courseId).stream().map(BaseVersionResponse::from).toList());
  }

  /** Lista las versiones del golden set del curso.
   * @param courseId curso a consultar.
   * @return página con las versiones del golden set. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.golden-set.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping
  public GoldenSetPage list(@PathVariable UUID courseId) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseTeacher(courseId, actor);
    return new GoldenSetPage(
        service.list(courseId).stream().map(CourseGoldenSetViewResponse::from).toList());
  }

  /** Crea un borrador de golden set vacío para el curso.
   * @param courseId curso propietario del golden set.
   * @param request nombre del golden set a crear.
   * @return 201 Created con el borrador creado. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping
  public ResponseEntity<CourseGoldenSetVersionResponse> create(
      @PathVariable UUID courseId,
      @RequestBody CreateGoldenSetDraft request) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    var created = service.createDraft(courseId, request.name(), actor);
    return ResponseEntity.created(
            URI.create(COURSES_PATH + courseId + GOLDEN_SETS_SEGMENT + created.id()))
        .body(CourseGoldenSetVersionResponse.from(created));
  }

  /** Agrega un caso al borrador de golden set del curso.
   * @param courseId curso propietario del golden set.
   * @param versionId versión en borrador a la que se agrega el caso.
   * @param input datos del caso a agregar.
   * @return 201 Created con el caso agregado. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{versionId}/cases")
  public ResponseEntity<GoldenSetCaseSummaryResponse> addCase(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId,
      @RequestBody GoldenSetCaseInputRequest input) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    var created = service.addCase(courseId, versionId, input.toInput(), actor);
    return ResponseEntity.created(
            URI.create(
                COURSES_PATH
                    + courseId
                    + GOLDEN_SETS_SEGMENT
                    + versionId
                    + "/cases/"
                    + created.id()))
        .body(GoldenSetCaseSummaryResponse.from(created));
  }

  /** Obtiene el detalle de una versión del golden set, incluyendo sus casos.
   * @param courseId curso propietario del golden set.
   * @param versionId versión a consultar.
   * @return el detalle de la versión solicitada. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.golden-set.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/{versionId}")
  public GoldenSetDetailResponse get(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseTeacher(courseId, actor);
    return GoldenSetDetailResponse.from(service.get(courseId, versionId));
  }

  /** Obtiene en una sola lectura los detalles de varias versiones del curso.
   * @param courseId curso propietario.
   * @param request versiones publicadas solicitadas.
   * @return detalles con sus casos, en el orden recibido.
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/details:batch")
  public GoldenSetDetailsBatchResponse getDetailsBatch(
      @PathVariable UUID courseId,
      @Valid @RequestBody GoldenSetDetailsBatchRequest request) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseTeacher(courseId, actor);
    return GoldenSetDetailsBatchResponse.from(service.getDetails(courseId, request.versionIds()));
  }

  /** @param courseId curso propietario del golden set.
   * @param versionId versión en borrador a la que pertenece el caso.
   * @param caseId caso a actualizar.
   * @param input datos actualizados del caso.
   * @return el caso actualizado. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PatchMapping("/{versionId}/cases/{caseId}")
  public GoldenSetCaseSummaryResponse updateCase(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId,
      @PathVariable UUID caseId,
      @RequestBody GoldenSetCaseInputRequest input) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    return GoldenSetCaseSummaryResponse.from(
        service.updateCase(courseId, versionId, caseId, input.toInput(), actor));
  }

  /** Quita un caso de un borrador del golden set del curso.
   * @param courseId curso propietario del golden set.
   * @param versionId versión en borrador a la que pertenece el caso.
   * @param caseId caso a quitar.
   * @return 204 No Content. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @DeleteMapping("/{versionId}/cases/{caseId}")
  public ResponseEntity<Void> deleteCase(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId,
      @PathVariable UUID caseId) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    service.deleteCase(courseId, versionId, caseId, actor);
    return ResponseEntity.noContent().build();
  }

  /** Publica una versión del golden set del curso como la vigente.
   * @param courseId curso propietario del golden set.
   * @param versionId versión a publicar.
   * @return 200 con el aviso de recalibración; no expira la calibración vigente. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{versionId}/publish")
  public ResponseEntity<GoldenSetPublicationResponse> publish(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    var notice = service.publish(courseId, versionId, actor);
    return ResponseEntity.ok(GoldenSetPublicationResponse.from(notice));
  }

  // Con Idempotency-Key, repetir el pedido (un reintento del front tras perder
  // la
  // respuesta) devuelve el mismo borrador, en su estado actual, en lugar de
  // crear
  // otro; sin el header se comporta como antes.
  /** Crea un nuevo borrador de golden set a partir de una versión publicada.
   * @param courseId curso propietario del golden set.
   * @param versionId versión publicada de la que se parte.
   * @param idempotencyKey clave del pedido, opcional.
   * @return 201 Created con el nuevo borrador. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{versionId}/next-version")
  public ResponseEntity<CourseGoldenSetVersionResponse> createNextVersion(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId,
      @RequestHeader(name = "Idempotency-Key", required = false) UUID idempotencyKey) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    var body = idempotencyKey == null
        ? CourseGoldenSetVersionResponse.from(service.createNextVersion(courseId, versionId, actor))
        : createNextVersionOnce(courseId, versionId, idempotencyKey, actor);
    return ResponseEntity.created(
            URI.create(COURSES_PATH + courseId + GOLDEN_SETS_SEGMENT + body.id()))
        .body(body);
  }

  private CourseGoldenSetVersionResponse createNextVersionOnce(
      UUID courseId, UUID versionId, UUID idempotencyKey, CallerIdentity actor) {
    return idempotentDrafts.createOnce(
        new IdempotentDraftCreation.Request(NEXT_VERSION_OPERATION, actor, idempotencyKey,
            IdempotentDraftCreation.fingerprint(courseId, versionId)),
        draftId -> service.findVersion(courseId, draftId).map(CourseGoldenSetVersionResponse::from),
        () -> CourseGoldenSetVersionResponse.from(
            service.createNextVersion(courseId, versionId, actor)),
        CourseGoldenSetVersionResponse::id);
  }

  /** Elimina un borrador de golden set que aún no fue usado en ninguna
   * calibración.
   * @param courseId curso propietario del golden set.
   * @param versionId borrador a eliminar.
   * @return 204 No Content. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @DeleteMapping("/{versionId}")
  public ResponseEntity<Void> deleteUnusedDraft(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    service.deleteUnusedDraft(courseId, versionId, actor);
    return ResponseEntity.noContent().build();
  }

  /**
   * @param items versiones del golden set del curso.
   */
  public record GoldenSetPage(List<CourseGoldenSetViewResponse> items) { }

  /**
   * @param items versiones publicadas del Golden Set base.
   */
  public record BaseVersionPage(List<BaseVersionResponse> items) { }

  /** Versión base publicada, en snake_case.
   * @param id versión base
   * @param familyId familia base
   * @param name nombre
   * @param version número de versión
   * @param caseCount casos de la versión */
  public record BaseVersionResponse(
      UUID id,
      @com.fasterxml.jackson.annotation.JsonProperty("family_id") UUID familyId,
      String name,
      int version,
      @com.fasterxml.jackson.annotation.JsonProperty("case_count") int caseCount) {

    /** @param source versión base de dominio
     * @return su respuesta HTTP */
    static BaseVersionResponse from(BaseGoldenSetVersion source) {
      return new BaseVersionResponse(
          source.id(), source.familyId(), source.name(), source.version(), source.caseCount());
    }
  }

  /**
   * @param name nombre del golden set a crear.
   */
  public record CreateGoldenSetDraft(String name) { }
}
