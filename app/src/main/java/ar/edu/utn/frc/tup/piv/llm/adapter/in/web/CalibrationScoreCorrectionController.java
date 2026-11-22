package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationScoreCorrectionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationScoreCorrectionService.Derived;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationVerificationIdempotency;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Corrección de puntajes de una calibración terminada: cada operación crea una
 * corrida derivada (ver {@link CalibrationScoreCorrectionService}). */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/calibrations")
public class CalibrationScoreCorrectionController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";
  /** Encabezado de idempotencia de las operaciones de corrección. */
  private static final String IDEMPOTENCY_HEADER = "Idempotency-Key";
  /** Permiso de escritura de calibraciones. */
  private static final String WRITE_PERMISSION = "llm.calibration.write";
  /** Ruta base de las calibraciones del curso, para el encabezado Location. */
  private static final String COURSES_PATH = "/api/llm/courses/";
  /** Operación del registro de idempotencia del lote de corrección. */
  private static final String BATCH_OPERATION = "CALIBRATION_CORRECT_REFERENCE_SCORES";
  /** Código de la confirmación pendiente, estable para la pantalla. */
  private static final String CONFIRMATION_CODE = "CALIBRATION_CONFIRMATION_REQUIRED";
  /** Serializador para calcular el hash canónico del cuerpo del lote. */
  private static final ObjectMapper CANONICAL_JSON = new ObjectMapper();

  /** Operaciones de corrección. */
  private final CalibrationScoreCorrectionService service;
  /** Resuelve la identidad del llamador. */
  private final GoldenSetAuthorization authorization;
  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courseAuthorization;
  /** Registro durable de claves: replay y reuso con otro cuerpo. */
  private final CalibrationVerificationIdempotency idempotency;

  /** @param serviceParam operaciones de corrección
   * @param authorizationParam identidad del llamador
   * @param courseAuthorizationParam autorización de rol docente sobre el curso
   * @param idempotencyParam registro de claves de idempotencia */
  public CalibrationScoreCorrectionController(CalibrationScoreCorrectionService serviceParam,
      GoldenSetAuthorization authorizationParam, CourseAuthorization courseAuthorizationParam,
      CalibrationVerificationIdempotency idempotencyParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
    this.idempotency = idempotencyParam;
  }

  /** Nota nueva de un caso dentro del lote.
   * @param caseId caso del golden set de la corrida
   * @param referenceScores notas nuevas, una por criterio */
  public record BatchCase(
      @JsonProperty("case_id") UUID caseId,
      @JsonProperty("reference_scores") Map<String, Integer> referenceScores) { }

  /** Cuerpo de la corrección por lote: todo o nada.
   * @param cases notas nuevas por caso; al menos uno, sin repetir
   * @param confirm true si el docente confirma cambios mayores a 20 puntos */
  public record BatchReferenceScoresRequest(List<BatchCase> cases, boolean confirm) { }

  /** Cuerpo de la corrección de una nota de referencia.
   * @param referenceScores notas nuevas por dimensión
   * @param confirm true si el docente confirma cambios mayores a 20 puntos */
  public record ReferenceScoresRequest(
      @JsonProperty("reference_scores") Map<String, Integer> referenceScores,
      boolean confirm) { }

  /** Cuerpo de las operaciones que pueden exigir confirmación.
   * @param confirm true si el docente confirma cambios mayores a 20 puntos */
  public record ConfirmRequest(boolean confirm) { }

  /** @param runId id de la corrida derivada creada por una corrección
   * @param parentRunId id de la corrida original
   * @param state estado inicial de la derivada
   * @param goldenSetVersionId versión del golden set que usa la derivada
   * @param casesToReevaluate casos que la derivada evaluará con el proveedor
   * @param sinReferenciaHumanaIndependiente true si una nota es MODEL_ACCEPTED */
  public record ScoreCorrectionRunResponse(
      @JsonProperty("run_id") UUID runId,
      @JsonProperty("parent_run_id") UUID parentRunId,
      String state,
      @JsonProperty("golden_set_version_id") UUID goldenSetVersionId,
      @JsonProperty("cases_to_reevaluate") int casesToReevaluate,
      @JsonProperty("sin_referencia_humana_independiente") boolean sinReferenciaHumanaIndependiente) {

    static ScoreCorrectionRunResponse from(Derived derived) {
      return new ScoreCorrectionRunResponse(derived.runId(), derived.parentRunId(), derived.state(),
          derived.goldenSetVersionId(), derived.casesToReevaluate(), derived.sinReferenciaHumanaIndependiente());
    }
  }

  /** @param courseId curso dueño
   * @param runId corrida original
   * @param caseId caso del golden set de la corrida
   * @param body notas nuevas y confirmación
   * @param idempotencyKey clave opcional para no duplicar la derivada
   * @return 201 con la derivada; corrige la nota de un caso, 0 llamadas */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE_PERMISSION,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PatchMapping("/{runId}/cases/{caseId}/reference-scores")
  public ResponseEntity<ScoreCorrectionRunResponse> correctReferenceScores(
      @PathVariable UUID courseId,
      @PathVariable UUID runId,
      @PathVariable UUID caseId,
      @RequestBody ReferenceScoresRequest body,
      @RequestHeader(value = IDEMPOTENCY_HEADER, required = false) UUID idempotencyKey) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    var derived = service.correctReferenceScores(courseId, runId, caseId, body.referenceScores(),
        new CalibrationScoreCorrectionService.Submission(body.confirm(), idempotencyKey, actor));
    return created(courseId, derived);
  }

  /** @param courseId curso dueño
   * @param runId corrida original
   * @param caseId caso a aceptar
   * @param body confirmación opcional
   * @param idempotencyKey clave opcional
   * @return 201 con la derivada; acepta las notas del modelo de un caso */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE_PERMISSION,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{runId}/cases/{caseId}:accept-model-scores")
  public ResponseEntity<ScoreCorrectionRunResponse> acceptCaseModelScores(
      @PathVariable UUID courseId,
      @PathVariable UUID runId,
      @PathVariable UUID caseId,
      @RequestBody(required = false) ConfirmRequest body,
      @RequestHeader(value = IDEMPOTENCY_HEADER, required = false) UUID idempotencyKey) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    var derived = service.acceptModelScores(courseId, runId, caseId,
        new CalibrationScoreCorrectionService.Submission(confirmed(body), idempotencyKey, actor));
    return created(courseId, derived);
  }

  /** Acepta las notas del modelo como referencia de todos los casos.
   * @param courseId curso dueño
   * @param runId corrida original
   * @param body confirmación opcional
   * @param idempotencyKey clave opcional
   * @return 201 con la corrida derivada; 0 llamadas al modelo */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE_PERMISSION,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{runId}:accept-model-scores")
  public ResponseEntity<ScoreCorrectionRunResponse> acceptAllModelScores(
      @PathVariable UUID courseId,
      @PathVariable UUID runId,
      @RequestBody(required = false) ConfirmRequest body,
      @RequestHeader(value = IDEMPOTENCY_HEADER, required = false) UUID idempotencyKey) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    var derived = service.acceptModelScores(courseId, runId, null,
        new CalibrationScoreCorrectionService.Submission(confirmed(body), idempotencyKey, actor));
    return created(courseId, derived);
  }

  /** Reevalúa un caso fallido o inestable, con sus 3 repeticiones.
   * @param courseId curso dueño
   * @param runId corrida original
   * @param caseId caso a reintentar
   * @param idempotencyKey clave opcional
   * @return 202 con la corrida derivada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE_PERMISSION,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{runId}/cases/{caseId}:retry")
  public ResponseEntity<ScoreCorrectionRunResponse> retryCase(
      @PathVariable UUID courseId,
      @PathVariable UUID runId,
      @PathVariable UUID caseId,
      @RequestHeader(value = IDEMPOTENCY_HEADER, required = false) UUID idempotencyKey) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    var derived = service.retryCase(courseId, runId, caseId, idempotencyKey, actor);
    return ResponseEntity.accepted()
        .location(URI.create(COURSES_PATH + courseId + "/calibrations/" + derived.runId()))
        .body(ScoreCorrectionRunResponse.from(derived));
  }

  /** Vuelve a juzgar la corrida con las salidas guardadas; 0 llamadas.
   * @param courseId curso dueño
   * @param runId corrida original
   * @param idempotencyKey clave opcional
   * @return 201 con la corrida derivada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE_PERMISSION,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{runId}:re-verdict")
  public ResponseEntity<ScoreCorrectionRunResponse> reVerdict(
      @PathVariable UUID courseId,
      @PathVariable UUID runId,
      @RequestHeader(value = IDEMPOTENCY_HEADER, required = false) UUID idempotencyKey) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    return created(courseId, service.reVerdict(courseId, runId, idempotencyKey, actor));
  }

  /** Corrige las notas de varios casos en un pedido, todo o nada.
   * @param courseId curso dueño
   * @param runId corrida original terminada
   * @param body casos con sus notas nuevas y la confirmación
   * @param idempotencyKey clave del intento del docente, obligatoria
   * @return 201 con la corrida derivada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE_PERMISSION,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{runId}:correct-reference-scores")
  public ResponseEntity<ScoreCorrectionRunResponse> correctReferenceScoresBatch(
      @PathVariable UUID courseId,
      @PathVariable UUID runId,
      @RequestBody BatchReferenceScoresRequest body,
      @RequestHeader(IDEMPOTENCY_HEADER) UUID idempotencyKey) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    String hash = batchHash(runId, body);
    var replay = idempotency.replay(BATCH_OPERATION, actor, idempotencyKey, hash);
    if (replay.isPresent()) {
      return createdAt(courseId, idempotency.convert(replay.get(), ScoreCorrectionRunResponse.class));
    }
    try {
      var derived = service.correctReferenceScoresBatch(courseId, runId, toCaseScores(body),
          new CalibrationScoreCorrectionService.Submission(body.confirm(), idempotencyKey, actor));
      var response = ScoreCorrectionRunResponse.from(derived);
      idempotency.complete(BATCH_OPERATION, actor, idempotencyKey, derived.runId(), response);
      return createdAt(courseId, response);
    } catch (RuntimeException failure) {
      idempotency.release(BATCH_OPERATION, actor, idempotencyKey);
      throw failure;
    }
  }

  /** Responde 409 con las notas que cambian más de 20 puntos sin confirmar.
   * @param failure cambios que exigen confirmación
   * @return problema RFC 7807 con las diferencias */
  @ExceptionHandler(CalibrationScoreCorrectionService.ConfirmationRequiredException.class)
  public ResponseEntity<ProblemDetail> confirmationRequired(
      CalibrationScoreCorrectionService.ConfirmationRequiredException failure) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, failure.getMessage());
    problem.setTitle("Confirmación requerida");
    problem.setProperty("error", "confirmation_required");
    problem.setProperty("code", CONFIRMATION_CODE);
    problem.setProperty("threshold", CalibrationScoreCorrectionService.CONFIRMATION_THRESHOLD);
    problem.setProperty("differences", failure.differences());
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body(problem);
  }

  private static boolean confirmed(ConfirmRequest body) {
    return body != null && body.confirm();
  }

  private static ResponseEntity<ScoreCorrectionRunResponse> created(UUID courseId, Derived derived) {
    return createdAt(courseId, ScoreCorrectionRunResponse.from(derived));
  }

  private static ResponseEntity<ScoreCorrectionRunResponse> createdAt(UUID courseId,
      ScoreCorrectionRunResponse body) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .location(URI.create(COURSES_PATH + courseId + "/calibrations/" + body.runId()))
        .body(body);
  }

  private static List<CalibrationScoreCorrectionService.CaseScores> toCaseScores(
      BatchReferenceScoresRequest body) {
    if (body.cases() == null) {
      return List.of();
    }
    return body.cases().stream()
        .map(item -> item == null
            ? new CalibrationScoreCorrectionService.CaseScores(null, null)
            : new CalibrationScoreCorrectionService.CaseScores(item.caseId(), item.referenceScores()))
        .toList();
  }

  // Mismo intento: mismas notas y confirmación, en cualquier orden de casos.
  // Otro contenido con la misma clave da otro hash y se rechaza (422).
  private static String batchHash(UUID runId, BatchReferenceScoresRequest body) {
    List<Map<String, Object>> cases = new ArrayList<>();
    if (body.cases() != null) {
      body.cases().stream()
          .sorted(Comparator.comparing(CalibrationScoreCorrectionController::caseSortKey))
          .forEach(item -> {
            Map<String, Object> canonical = new LinkedHashMap<>();
            canonical.put("case_id", item == null || item.caseId() == null ? null : item.caseId().toString());
            canonical.put("reference_scores", item == null || item.referenceScores() == null
                ? null : new TreeMap<>(item.referenceScores()));
            cases.add(canonical);
          });
    }
    Map<String, Object> canonical = new LinkedHashMap<>();
    canonical.put("run_id", runId.toString());
    canonical.put("confirm", body.confirm());
    canonical.put("cases", cases);
    try {
      byte[] bytes = CANONICAL_JSON.writeValueAsBytes(canonical);
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (JsonProcessingException | NoSuchAlgorithmException failure) {
      throw new IllegalStateException("No se pudo calcular el hash del pedido de corrección", failure);
    }
  }

  private static String caseSortKey(BatchCase item) {
    return item == null || item.caseId() == null ? "" : item.caseId().toString();
  }
}
