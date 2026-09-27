package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetView;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.util.MultiValueMap;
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

/** CRUD del golden-set de un curso y sus casos. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/golden-sets")
public class CourseGoldenSetController {
  /** Prefijo de ruta común a las URIs `Location` que devuelve este controller. */
  private static final String COURSES_PATH = "/api/llm/courses/";

  /** Segmento de ruta de golden sets, usado al armar URIs `Location`. */
  private static final String GOLDEN_SETS_SEGMENT = "/golden-sets/";

  /** Orquesta el ciclo de vida de los golden sets por curso. */
  private final CourseGoldenSetService service;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;

  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courseAuthorization;

  /** @param serviceParam servicio de golden sets del curso.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre */
  public CourseGoldenSetController(
      CourseGoldenSetService serviceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
  }

  /** Copia una versión base publicada del golden set institucional como
   * del curso.
   * @param courseId curso propietario de la copia.
   * @param baseVersionId versión base institucional a copiar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return 201 Created con el borrador copiado. */
  @PostMapping("/copy-from-base/{baseVersionId}")
  public ResponseEntity<CourseGoldenSetVersion> copyFromBase(
      @PathVariable UUID courseId,
      @PathVariable UUID baseVersionId,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    courseAuthorization.requireTeacher(courseId, actor, headers);
    var copy = service.copyFromPublishedBase(courseId, baseVersionId, actor);
    return ResponseEntity.created(
            URI.create(COURSES_PATH + courseId + GOLDEN_SETS_SEGMENT + copy.id()))
        .body(copy);
  }

  /** Lista las versiones del golden set del curso.
   * @param courseId curso a consultar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return página con las versiones del golden set. */
  @GetMapping
  public GoldenSetPage list(@PathVariable UUID courseId, @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    courseAuthorization.requireTeacher(courseId, actor, headers);
    return new GoldenSetPage(service.list(courseId));
  }

  /** Crea un borrador de golden set vacío para el curso.
   * @param courseId curso propietario del golden set.
   * @param request nombre del golden set a crear.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return 201 Created con el borrador creado. */
  @PostMapping
  public ResponseEntity<CourseGoldenSetVersion> create(
      @PathVariable UUID courseId,
      @RequestBody CreateGoldenSetDraft request,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    courseAuthorization.requireTeacher(courseId, actor, headers);
    var created = service.createDraft(courseId, request.name(), actor);
    return ResponseEntity.created(
            URI.create(COURSES_PATH + courseId + GOLDEN_SETS_SEGMENT + created.id()))
        .body(created);
  }

  /** Agrega un caso al borrador de golden set del curso.
   * @param courseId curso propietario del golden set.
   * @param versionId versión en borrador a la que se agrega el caso.
   * @param input datos del caso a agregar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return 201 Created con el caso agregado. */
  @PostMapping("/{versionId}/cases")
  public ResponseEntity<GoldenSetCaseSummary> addCase(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId,
      @RequestBody GoldenSetCaseInput input,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    courseAuthorization.requireTeacher(courseId, actor, headers);
    var created = service.addCase(courseId, versionId, input, actor);
    return ResponseEntity.created(
            URI.create(
                COURSES_PATH
                    + courseId
                    + GOLDEN_SETS_SEGMENT
                    + versionId
                    + "/cases/"
                    + created.id()))
        .body(created);
  }

  /** Obtiene el detalle de una versión del golden set, incluyendo sus casos.
   * @param courseId curso propietario del golden set.
   * @param versionId versión a consultar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return el detalle de la versión solicitada. */
  @GetMapping("/{versionId}")
  public GoldenSetDetail get(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    courseAuthorization.requireTeacher(courseId, actor, headers);
    return service.get(courseId, versionId);
  }

  /** @param courseId curso propietario del golden set.
   * @param versionId versión en borrador a la que pertenece el caso.
   * @param caseId caso a actualizar.
   * @param input datos actualizados del caso.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return el caso actualizado. */
  @PatchMapping("/{versionId}/cases/{caseId}")
  public GoldenSetCaseSummary updateCase(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId,
      @PathVariable UUID caseId,
      @RequestBody GoldenSetCaseInput input,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    courseAuthorization.requireTeacher(courseId, actor, headers);
    return service.updateCase(courseId, versionId, caseId, input, actor);
  }

  /** Publica una versión del golden set del curso como la vigente.
   * @param courseId curso propietario del golden set.
   * @param versionId versión a publicar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return 200 OK. */
  @PostMapping("/{versionId}/publish")
  public ResponseEntity<Void> publish(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    courseAuthorization.requireTeacher(courseId, actor, headers);
    service.publish(courseId, versionId, actor);
    return ResponseEntity.ok().build();
  }

  /** Crea un nuevo borrador de golden set a partir de una versión publicada.
   * @param courseId curso propietario del golden set.
   * @param versionId versión publicada de la que se parte.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return 201 Created con el nuevo borrador. */
  @PostMapping("/{versionId}/next-version")
  public ResponseEntity<CourseGoldenSetVersion> createNextVersion(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    courseAuthorization.requireTeacher(courseId, actor, headers);
    var created = service.createNextVersion(courseId, versionId, actor);
    return ResponseEntity.created(
            URI.create(COURSES_PATH + courseId + GOLDEN_SETS_SEGMENT + created.id()))
        .body(created);
  }

  /** Elimina un borrador de golden set que aún no fue usado en ninguna
   * calibración.
   * @param courseId curso propietario del golden set.
   * @param versionId borrador a eliminar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return 204 No Content. */
  @DeleteMapping("/{versionId}")
  public ResponseEntity<Void> deleteUnusedDraft(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    courseAuthorization.requireTeacher(courseId, actor, headers);
    service.deleteUnusedDraft(courseId, versionId, actor);
    return ResponseEntity.noContent().build();
  }

  /** @param items versiones del golden set del curso. */
  public record GoldenSetPage(List<CourseGoldenSetView> items) { }

  /** @param name nombre del golden set a crear. */
  public record CreateGoldenSetDraft(String name) { }
}
