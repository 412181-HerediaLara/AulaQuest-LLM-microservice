package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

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
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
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

/** CRUD del golden-set de un curso y sus casos. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/golden-sets")
public class CourseGoldenSetController {
  /** Prefijo de ruta común a las URIs `Location` que devuelve este controller. */
  private static final String COURSES_PATH = "/api/llm/courses/";

  /** Segmento de ruta de golden sets, usado al armar URIs `Location`. */
  private static final String GOLDEN_SETS_SEGMENT = "/golden-sets/";

  /** Espacio de nombres de las claves de idempotencia de "Versión siguiente". */
  private static final String NEXT_VERSION_OPERATION = "course-golden-set-next-version";

  /** Orquesta el ciclo de vida de los golden sets por curso. */
  private final CourseGoldenSetService service;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;

  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courseAuthorization;

  /** Respuestas ya dadas, por Idempotency-Key. */
  private final VerificationIdempotencyPort idempotency;

  /** Guarda y devuelve la respuesta repetida tal cual. */
  private final ObjectMapper mapper;

  /** @param serviceParam servicio de golden sets del curso.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre
   * @param idempotencyParam respuestas por Idempotency-Key.
   * @param mapperParam serializador JSON de las respuestas repetidas. */
  public CourseGoldenSetController(
      CourseGoldenSetService serviceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam,
      VerificationIdempotencyPort idempotencyParam,
      ObjectMapper mapperParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
    this.idempotency = idempotencyParam;
    this.mapper = mapperParam;
  }

  /** Copia una versión base publicada del golden set institucional como
   * del curso.
   * @param courseId curso propietario de la copia.
   * @param baseVersionId versión base institucional a copiar.
   * @return 201 Created con el borrador copiado. */
  @PostMapping("/copy-from-base/{baseVersionId}")
  public ResponseEntity<CourseGoldenSetVersionResponse> copyFromBase(
      @PathVariable UUID courseId,
      @PathVariable UUID baseVersionId) {
    var actor = authorization.requireHumanTeacherOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    var copy = service.copyFromPublishedBase(courseId, baseVersionId, actor);
    return ResponseEntity.created(
            URI.create(COURSES_PATH + courseId + GOLDEN_SETS_SEGMENT + copy.id()))
        .body(CourseGoldenSetVersionResponse.from(copy));
  }

  /** Lista las versiones del golden set del curso.
   * @param courseId curso a consultar.
   * @return página con las versiones del golden set. */
  @GetMapping
  public GoldenSetPage list(@PathVariable UUID courseId) {
    var actor = authorization.requireHumanTeacherOrService();
    courseAuthorization.requireCourseTeacher(courseId, actor);
    return new GoldenSetPage(
        service.list(courseId).stream().map(CourseGoldenSetViewResponse::from).toList());
  }

  /** Crea un borrador de golden set vacío para el curso.
   * @param courseId curso propietario del golden set.
   * @param request nombre del golden set a crear.
   * @return 201 Created con el borrador creado. */
  @PostMapping
  public ResponseEntity<CourseGoldenSetVersionResponse> create(
      @PathVariable UUID courseId,
      @RequestBody CreateGoldenSetDraft request) {
    var actor = authorization.requireHumanTeacherOrService();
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
  @PostMapping("/{versionId}/cases")
  public ResponseEntity<GoldenSetCaseSummaryResponse> addCase(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId,
      @RequestBody GoldenSetCaseInputRequest input) {
    var actor = authorization.requireHumanTeacherOrService();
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
  @GetMapping("/{versionId}")
  public GoldenSetDetailResponse get(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId) {
    var actor = authorization.requireHumanTeacherOrService();
    courseAuthorization.requireCourseTeacher(courseId, actor);
    return GoldenSetDetailResponse.from(service.get(courseId, versionId));
  }

  /** Obtiene en una sola lectura los detalles de varias versiones del curso.
   * @param courseId curso propietario.
   * @param request versiones publicadas solicitadas.
   * @return detalles con sus casos, en el orden recibido.
   */
  @PostMapping("/details:batch")
  public GoldenSetDetailsBatchResponse getDetailsBatch(
      @PathVariable UUID courseId,
      @Valid @RequestBody GoldenSetDetailsBatchRequest request) {
    var actor = authorization.requireHumanTeacherOrService();
    courseAuthorization.requireCourseTeacher(courseId, actor);
    return GoldenSetDetailsBatchResponse.from(service.getDetails(courseId, request.versionIds()));
  }

  /** @param courseId curso propietario del golden set.
   * @param versionId versión en borrador a la que pertenece el caso.
   * @param caseId caso a actualizar.
   * @param input datos actualizados del caso.
   * @return el caso actualizado. */
  @PatchMapping("/{versionId}/cases/{caseId}")
  public GoldenSetCaseSummaryResponse updateCase(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId,
      @PathVariable UUID caseId,
      @RequestBody GoldenSetCaseInputRequest input) {
    var actor = authorization.requireHumanTeacherOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    return GoldenSetCaseSummaryResponse.from(
        service.updateCase(courseId, versionId, caseId, input.toInput(), actor));
  }

  /** Publica una versión del golden set del curso como la vigente.
   * @param courseId curso propietario del golden set.
   * @param versionId versión a publicar.
   * @return 200 OK. */
  @PostMapping("/{versionId}/publish")
  public ResponseEntity<Void> publish(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId) {
    var actor = authorization.requireHumanTeacherOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    service.publish(courseId, versionId, actor);
    return ResponseEntity.ok().build();
  }

  // Con Idempotency-Key, repetir el pedido (un reintento del front tras perder la
  // respuesta) devuelve el mismo borrador en lugar de crear otro; sin el header se
  // comporta como antes.
  /** Crea un nuevo borrador de golden set a partir de una versión publicada.
   * @param courseId curso propietario del golden set.
   * @param versionId versión publicada de la que se parte.
   * @param idempotencyKey clave del pedido, opcional.
   * @return 201 Created con el nuevo borrador. */
  @PostMapping("/{versionId}/next-version")
  public ResponseEntity<CourseGoldenSetVersionResponse> createNextVersion(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId,
      @RequestHeader(name = "Idempotency-Key", required = false) UUID idempotencyKey) {
    var actor = authorization.requireHumanTeacherOrService();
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
    var replayed = idempotency.replay(
        NEXT_VERSION_OPERATION, actor, idempotencyKey, fingerprint(courseId, versionId));
    if (replayed.isPresent()) {
      return read(replayed.get());
    }
    try {
      var body = CourseGoldenSetVersionResponse.from(
          service.createNextVersion(courseId, versionId, actor));
      idempotency.complete(
          NEXT_VERSION_OPERATION, actor, idempotencyKey, body.id(), mapper.valueToTree(body));
      return body;
    } catch (RuntimeException failure) {
      idempotency.release(NEXT_VERSION_OPERATION, actor, idempotencyKey);
      throw failure;
    }
  }

  private CourseGoldenSetVersionResponse read(JsonNode stored) {
    try {
      return mapper.treeToValue(stored, CourseGoldenSetVersionResponse.class);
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

  /** Elimina un borrador de golden set que aún no fue usado en ninguna
   * calibración.
   * @param courseId curso propietario del golden set.
   * @param versionId borrador a eliminar.
   * @return 204 No Content. */
  @DeleteMapping("/{versionId}")
  public ResponseEntity<Void> deleteUnusedDraft(
      @PathVariable UUID courseId,
      @PathVariable UUID versionId) {
    var actor = authorization.requireHumanTeacherOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    service.deleteUnusedDraft(courseId, versionId, actor);
    return ResponseEntity.noContent().build();
  }

  /** @param items versiones del golden set del curso. */
  public record GoldenSetPage(List<CourseGoldenSetViewResponse> items) { }

  /** @param name nombre del golden set a crear. */
  public record CreateGoldenSetDraft(String name) { }
}
