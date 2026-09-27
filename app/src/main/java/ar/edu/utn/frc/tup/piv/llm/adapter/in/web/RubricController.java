package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricPublicationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.util.MultiValueMap;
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
  /** Longitud máxima aceptada para el nombre de una rúbrica. */
  private static final int MAX_NAME_LENGTH = 160;

  /** Publica versiones de rúbrica como vigentes. */
  private final RubricPublicationService publicationService;

  /** Orquesta el ciclo de vida de los borradores de rúbrica. */
  private final RubricDraftService draftService;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;

  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courseAuthorization;

  /** @param publicationServiceParam servicio de publicación de rúbricas.
   * @param draftServiceParam servicio de borradores de rúbrica.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre */
  public RubricController(
      RubricPublicationService publicationServiceParam,
      RubricDraftService draftServiceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam) {
    this.publicationService = publicationServiceParam;
    this.draftService = draftServiceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
  }

  /** Lista las versiones de rúbrica del curso.
   * @param courseId curso a consultar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return página con las versiones de rúbrica. */
  @GetMapping
  public RubricPage list(@PathVariable UUID courseId, @RequestHeader MultiValueMap<String, String> headers) {
    authorize(courseId, headers);
    return new RubricPage(draftService.list(courseId));
  }

  /** Obtiene una versión puntual de rúbrica del curso.
   * @param courseId curso propietario de la rúbrica.
   * @param versionId versión a consultar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return la versión solicitada. */
  @GetMapping("/{versionId}")
  public RubricDraftService.RubricVersion get(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId,
      @RequestHeader MultiValueMap<String, String> headers) {
    authorize(courseId, headers);
    return draftService.get(courseId, versionId);
  }

  /** Crea un borrador de rúbrica del curso a partir de una plantilla
   * institucional.
   * @param courseId curso propietario de la rúbrica.
   * @param input plantilla base y nombre de la nueva rúbrica.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return 201 Created con el borrador creado. */
  @PostMapping
  public ResponseEntity<RubricDraftService.RubricVersion> create(
      @PathVariable UUID courseId,
      @Valid @RequestBody CreateFromTemplateRequest input,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorize(courseId, headers);
    var created =
        draftService.createFromTemplate(courseId, input.templateVersionId(), input.name(), actor);
    return ResponseEntity.created(
            java.net.URI.create("/api/llm/courses/" + courseId + "/rubrics/" + created.id()))
        .body(created);
  }

  /** @param templateVersionId plantilla institucional base de la rúbrica.
   * @param name nombre de la nueva rúbrica. */
  public record CreateFromTemplateRequest(
      @NotNull UUID templateVersionId, @NotBlank @Size(max = MAX_NAME_LENGTH) String name) { }

  /** @param courseId curso propietario de la rúbrica.
   * @param versionId versión a modificar.
   * @param revision revisión esperada (control de concurrencia optimista
   * @param input contenido actualizado de la rúbrica.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return la versión de rúbrica actualizada. */
  @PatchMapping("/{versionId}")
  public RubricDraftService.RubricVersion autosave(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId,
      @RequestHeader("If-Match") long revision,
      @Valid @RequestBody RubricDraftService.RubricInput input,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorize(courseId, headers);
    return draftService.autosave(courseId, versionId, revision, input, actor);
  }

  /** Crea un nuevo borrador de rúbrica a partir de una versión publicada.
   * @param courseId curso propietario de la rúbrica.
   * @param versionId versión publicada de la que se parte.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return 201 Created con el nuevo borrador. */
  @PostMapping("/{versionId}/next-version")
  public ResponseEntity<RubricDraftService.RubricVersion> createNextVersion(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorize(courseId, headers);
    var created = draftService.createNextVersion(courseId, versionId, actor);
    return ResponseEntity.created(
            java.net.URI.create("/api/llm/courses/" + courseId + "/rubrics/" + created.id()))
        .body(created);
  }

  /** Publica una versión de rúbrica del curso como la vigente.
   * @param courseId curso propietario de la rúbrica.
   * @param versionId versión a publicar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return 204 No Content. */
  @PostMapping("/{versionId}/publish")
  public ResponseEntity<Void> publish(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorize(courseId, headers);
    publicationService.publish(courseId, versionId, actor);
    return ResponseEntity.noContent().build();
  }

  private ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity authorize(
      UUID courseId, MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    courseAuthorization.requireTeacher(courseId, actor, headers);
    return actor;
  }

  /** @param items versiones de rúbrica del curso. */
  public record RubricPage(List<RubricDraftService.RubricVersion> items) { }
}
