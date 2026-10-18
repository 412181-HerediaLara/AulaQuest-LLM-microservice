package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.RubricInputRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.RubricVersionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricPublicationService;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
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

  /** Respuestas ya dadas, por Idempotency-Key. */
  private final VerificationIdempotencyPort idempotency;

  /** Guarda y devuelve la respuesta repetida tal cual. */
  private final ObjectMapper mapper;

  /** @param publicationServiceParam servicio de publicación de rúbricas.
   * @param draftServiceParam servicio de borradores de rúbrica.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre
   * @param idempotencyParam respuestas por Idempotency-Key.
   * @param mapperParam serializador JSON de las respuestas repetidas. */
  public RubricController(
      RubricPublicationService publicationServiceParam,
      RubricDraftService draftServiceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam,
      VerificationIdempotencyPort idempotencyParam,
      ObjectMapper mapperParam) {
    this.publicationService = publicationServiceParam;
    this.draftService = draftServiceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
    this.idempotency = idempotencyParam;
    this.mapper = mapperParam;
  }

  /** Lista las versiones de rúbrica del curso.
   * @param courseId curso a consultar.
   * @return página con las versiones de rúbrica. */
  @GetMapping
  public RubricPage list(@PathVariable UUID courseId) {
    authorize(courseId);
    return new RubricPage(
        draftService.list(courseId).stream().map(RubricVersionResponse::from).toList());
  }

  /** Obtiene una versión puntual de rúbrica del curso.
   * @param courseId curso propietario de la rúbrica.
   * @param versionId versión a consultar.
   * @return la versión solicitada. */
  @GetMapping("/{versionId}")
  public RubricVersionResponse get(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId) {
    authorize(courseId);
    return RubricVersionResponse.from(draftService.get(courseId, versionId));
  }

  /** Crea un borrador de rúbrica del curso a partir de una plantilla
   * institucional.
   * @param courseId curso propietario de la rúbrica.
   * @param input plantilla base y nombre de la nueva rúbrica.
   * @return 201 Created con el borrador creado. */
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

  // Con Idempotency-Key, repetir el pedido (un reintento del front tras perder la
  // respuesta) devuelve el mismo borrador en lugar de crear otro; sin el header se
  // comporta como antes.
  /** Crea un nuevo borrador de rúbrica a partir de una versión publicada.
   * @param courseId curso propietario de la rúbrica.
   * @param versionId versión publicada de la que se parte.
   * @param idempotencyKey clave del pedido, opcional.
   * @return 201 Created con el nuevo borrador. */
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
    var replayed = idempotency.replay(
        NEXT_VERSION_OPERATION, actor, idempotencyKey, fingerprint(courseId, versionId));
    if (replayed.isPresent()) {
      return read(replayed.get());
    }
    try {
      var body = RubricVersionResponse.from(
          draftService.createNextVersion(courseId, versionId, actor));
      idempotency.complete(
          NEXT_VERSION_OPERATION, actor, idempotencyKey, body.id(), toTree(body));
      return body;
    } catch (RuntimeException failure) {
      idempotency.release(NEXT_VERSION_OPERATION, actor, idempotencyKey);
      throw failure;
    }
  }

  // Pasa por el texto y no por valueToTree: el árbol de Jackson normaliza los
  // BigDecimal (30.0 → 30) y el reintento no devolvería la misma respuesta.
  private JsonNode toTree(RubricVersionResponse body) {
    try {
      return mapper.readTree(mapper.writeValueAsString(body));
    } catch (JsonProcessingException unwritable) {
      throw new IllegalStateException("No se pudo guardar la solicitud idempotente", unwritable);
    }
  }

  private RubricVersionResponse read(JsonNode stored) {
    try {
      return mapper.treeToValue(stored, RubricVersionResponse.class);
    } catch (JsonProcessingException unreadable) {
      throw new IllegalStateException("No se pudo leer la solicitud idempotente", unreadable);
    }
  }

  private static String fingerprint(UUID courseId, UUID versionId) {
    String canonical = courseId + "|" + versionId;
    try {
      return HexFormat.of().formatHex(
          MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 no disponible", impossible);
    }
  }

  /** Publica una versión de rúbrica del curso como la vigente.
   * @param courseId curso propietario de la rúbrica.
   * @param versionId versión a publicar.
   * @return 204 No Content. */
  @PostMapping("/{versionId}/publish")
  public ResponseEntity<Void> publish(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId) {
    var actor = authorizeMutation(courseId);
    publicationService.publish(courseId, versionId, actor);
    return ResponseEntity.noContent().build();
  }

  private CallerIdentity authorize(
      UUID courseId) {
    var actor = authorization.requireHumanTeacherOrService();
    courseAuthorization.requireCourseTeacher(courseId, actor);
    return actor;
  }

  private CallerIdentity authorizeMutation(
      UUID courseId) {
    var actor = authorization.requireHumanTeacherOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    return actor;
  }

  /** @param items versiones de rúbrica del curso. */
  public record RubricPage(List<RubricVersionResponse> items) { }
}
