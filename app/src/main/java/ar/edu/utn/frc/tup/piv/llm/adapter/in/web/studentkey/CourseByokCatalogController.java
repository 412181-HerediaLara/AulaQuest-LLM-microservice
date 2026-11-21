package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.CourseByokCatalogDtos.CatalogResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.CourseByokCatalogDtos.ModelItem;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.CourseByokCatalogDtos.ModelRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.CourseByokCatalogDtos.ProviderItem;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.CourseByokCatalogDtos.ProviderRequest;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseByokCatalogService;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Proveedores y modelos BYOK que el profesor carga para su curso. El curso es
 * de la organización del pedido; otro responde 404. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/student-key-catalog")
public class CourseByokCatalogController {
  /** Permiso de todas las rutas, el mismo de la política del curso. */
  private static final String MANAGE = "llm.student-key-policy.manage";

  /** Casos de uso del catálogo del curso. */
  private final CourseByokCatalogService service;
  /** Docente activo del curso. */
  private final CourseAuthorization courses;
  /** ADMIN o servicio delegante. */
  private final GoldenSetAuthorization authorization;

  /** @param serviceParam casos de uso
   * @param coursesParam autorización de docente del curso
   * @param authorizationParam autorización base */
  public CourseByokCatalogController(CourseByokCatalogService serviceParam, CourseAuthorization coursesParam,
      GoldenSetAuthorization authorizationParam) {
    this.service = serviceParam;
    this.courses = coursesParam;
    this.authorization = authorizationParam;
  }

  /** @param courseId curso
   * @return el catálogo que ve el curso */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = MANAGE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping
  public CatalogResponse get(@PathVariable UUID courseId) {
    GatewayUserSupport.requireHumanAccount();
    courses.requireCourseManager(courseId, authorization::require);
    return CatalogResponse.from(service.view(courseId));
  }

  /** @param courseId curso
   * @param request proveedor conocido u "otro"
   * @return 201 con el proveedor; 200 si reutiliza el de la organización */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = MANAGE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/providers")
  public ResponseEntity<ProviderItem> addProvider(@PathVariable UUID courseId,
      @RequestBody ProviderRequest request) {
    GatewayUserSupport.requireHumanAccount();
    CallerIdentity actor = courses.requireCourseEditor(courseId, authorization::require);
    var created = service.addProvider(courseId, request.toDraft(), requireUser(actor));
    // Reutilizar el de la organización no crea nada: 200 en vez de 201.
    HttpStatus status = created.courseCohortId() == null ? HttpStatus.OK : HttpStatus.CREATED;
    return ResponseEntity.status(status).body(ProviderItem.from(created));
  }

  /** @param courseId curso
   * @param id proveedor del curso */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = MANAGE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @DeleteMapping("/providers/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void removeProvider(@PathVariable UUID courseId, @PathVariable UUID id) {
    GatewayUserSupport.requireHumanAccount();
    courses.requireCourseEditor(courseId, authorization::require);
    service.removeProvider(courseId, id);
  }

  /** @param courseId curso
   * @param request modelo y aceptación de la retención
   * @return el modelo creado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = MANAGE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/models")
  @ResponseStatus(HttpStatus.CREATED)
  public ModelItem addModel(@PathVariable UUID courseId, @RequestBody ModelRequest request) {
    GatewayUserSupport.requireHumanAccount();
    CallerIdentity actor = courses.requireCourseEditor(courseId, authorization::require);
    return ModelItem.from(service.addModel(courseId, request.provider(), request.modelId(),
        request.acceptRetention(), requireUser(actor)));
  }

  /** @param courseId curso
   * @param deploymentId modelo del curso */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = MANAGE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @DeleteMapping("/models/{deploymentId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void removeModel(@PathVariable UUID courseId, @PathVariable UUID deploymentId) {
    GatewayUserSupport.requireHumanAccount();
    courses.requireCourseEditor(courseId, authorization::require);
    service.removeModel(courseId, deploymentId);
  }

  private static UUID requireUser(CallerIdentity actor) {
    if (actor.delegatedUserId() == null) {
      throw LlmErrorCode.FORBIDDEN.exception("Requiere un usuario");
    }
    return actor.delegatedUserId();
  }
}
