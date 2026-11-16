package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.CourseGoldenSetVersionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.RubricPackDeriveGoldenSetRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.RubricPackInputRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.RubricPackPublishResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.RubricPackPublishRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.RubricPackResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import java.net.URI;
import java.util.List;
import java.util.UUID;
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

/** Recurso de packs modulares configurables por curso. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/rubric-packs")
public class CourseRubricPackController {

  /** Authorization rule for these endpoints. */
  private static final String AUTHZ_PERMISSION_LLM_RUBRIC_WRITE = "llm.rubric.write";
  /** Casos de uso de packs configurables. */
  private final CourseRubricPackService packs;
  /** Autoriza identidad docente humana. */
  private final GoldenSetAuthorization authorization;
  /** Autoriza el acceso y mutación dentro del curso. */
  private final CourseAuthorization courseAuthorization;

  /**
   * Construye el recurso HTTP de packs.
   * @param packsParam casos de uso de packs
   * @param authorizationParam autorización de docente
   * @param courseAuthorizationParam autorización por curso
   */
  public CourseRubricPackController(CourseRubricPackService packsParam,
      GoldenSetAuthorization authorizationParam, CourseAuthorization courseAuthorizationParam) {
    this.packs = packsParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
  }

  /**
   * Lista los packs configurables de un curso.
   * @param courseId curso propietario
   * @return página de versiones
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping
  public PackPage list(@PathVariable UUID courseId) {
    authorize(courseId);
    return new PackPage(packs.list(courseId).stream().map(RubricPackResponse::from).toList());
  }

  /**
   * Crea un borrador de pack.
   * @param courseId curso propietario
   * @param input contenido inicial
   * @return respuesta creada
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RUBRIC_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping
  public ResponseEntity<RubricPackResponse> create(@PathVariable UUID courseId,
      @RequestBody RubricPackInputRequest input) {
    var created = packs.create(courseId, input.toCommand(), authorizeMutation(courseId));
    URI location = URI.create("/api/llm/courses/" + courseId + "/rubric-packs/" + created.id());
    return ResponseEntity.created(location).body(RubricPackResponse.from(created));
  }

  /**
   * Obtiene una versión concreta del pack.
   * @param courseId curso propietario
   * @param versionId versión solicitada
   * @return contenido del pack
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/{versionId}")
  public RubricPackResponse get(@PathVariable UUID courseId, @PathVariable UUID versionId) {
    authorize(courseId);
    return RubricPackResponse.from(packs.get(courseId, versionId));
  }

  /**
   * Actualiza un borrador con revisión optimista.
   * @param courseId curso propietario
   * @param versionId versión a modificar
   * @param revision revisión esperada
   * @param input contenido nuevo
   * @return borrador actualizado
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RUBRIC_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PatchMapping("/{versionId}")
  public RubricPackResponse update(@PathVariable UUID courseId, @PathVariable UUID versionId,
      @RequestHeader("If-Match") long revision, @RequestBody RubricPackInputRequest input) {
    return RubricPackResponse.from(
        packs.update(courseId, versionId, revision, input.toCommand(), authorizeMutation(courseId)));
  }

  /**
   * Publica un borrador válido.
   * @param courseId curso propietario
   * @param versionId versión a publicar
   * @param request Golden Set usado para validar las referencias de cada clave
   * @return versión publicada
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RUBRIC_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/{versionId}/publish")
  public RubricPackPublishResponse publish(@PathVariable UUID courseId, @PathVariable UUID versionId,
      @RequestBody RubricPackPublishRequest request) {
    return RubricPackPublishResponse.from(packs.publish(courseId, versionId,
        request.goldenSetVersionId(), authorizeMutation(courseId)));
  }

  /**
   * Deriva un nuevo borrador de Golden Set para completar las claves de
   * dimensión actuales del pack, sin salir del flujo de armado del pack.
   * @param courseId curso propietario
   * @param versionId versión del pack que motiva la derivación
   * @param request Golden Set publicado del que se parte
   * @return el nuevo borrador de Golden Set, con las claves ya estampadas
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RUBRIC_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/{versionId}/derive-golden-set")
  public ResponseEntity<CourseGoldenSetVersionResponse> deriveGoldenSet(
      @PathVariable UUID courseId, @PathVariable UUID versionId,
      @RequestBody RubricPackDeriveGoldenSetRequest request) {
    var derived = packs.deriveGoldenSet(courseId, versionId, request.goldenSetVersionId(),
        authorizeMutation(courseId));
    URI location = URI.create("/api/llm/courses/" + courseId + "/golden-sets/" + derived.id());
    return ResponseEntity.created(location).body(CourseGoldenSetVersionResponse.from(derived));
  }

  /**
   * Crea el siguiente borrador desde una versión publicada.
   * @param courseId curso propietario
   * @param versionId versión publicada origen
   * @return respuesta creada
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RUBRIC_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/{versionId}/next-version")
  public ResponseEntity<RubricPackResponse> nextVersion(@PathVariable UUID courseId,
      @PathVariable UUID versionId) {
    var created = packs.nextVersion(courseId, versionId, authorizeMutation(courseId));
    URI location = URI.create("/api/llm/courses/" + courseId + "/rubric-packs/" + created.id());
    return ResponseEntity.created(location).body(RubricPackResponse.from(created));
  }

  /**
   * Retira lógicamente un pack sin usos.
   * @param courseId curso propietario
   * @param versionId versión de la familia a retirar
   * @return respuesta vacía
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RUBRIC_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @DeleteMapping("/{versionId}")
  public ResponseEntity<Void> retire(@PathVariable UUID courseId, @PathVariable UUID versionId) {
    packs.retire(courseId, versionId, authorizeMutation(courseId));
    return ResponseEntity.noContent().build();
  }

  private CallerIdentity authorize(UUID courseId) {
    var actor = authorization.requirePermittedUser();
    courseAuthorization.requireCourseTeacher(courseId, actor);
    return actor;
  }

  private CallerIdentity authorizeMutation(UUID courseId) {
    var actor = authorization.requirePermittedUser();
    courseAuthorization.requireCourseMutation(courseId, actor);
    return actor;
  }

  /**
   * Página de packs.
   * @param items elementos listados
   */
  public record PackPage(List<RubricPackResponse> items) { }
}
