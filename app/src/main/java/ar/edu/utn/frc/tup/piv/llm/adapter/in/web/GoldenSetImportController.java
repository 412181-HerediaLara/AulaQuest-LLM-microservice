package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.ImportBatchResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.GoldenSetImportService;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Importación de golden-sets por lote: validación, edición y commit de filas. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/golden-set-imports")
public class GoldenSetImportController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";


  /** Authorization rule for these endpoints. */
  private static final String AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE = "llm.golden-set.write";
  /** Orquesta la importación masiva de casos a un golden set (creación,
   * validación, commit). */
  private final GoldenSetImportService service;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization identity;

  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courses;

  /** @param s servicio de importación de golden sets.
   * @param i resolución de identidad del llamador.
   * @param c autorización de rol docente sobre el curso. */
  public GoldenSetImportController(
      GoldenSetImportService s, GoldenSetAuthorization i, CourseAuthorization c) {
    service = s;
    identity = i;
    courses = c;
  }

  /** Crea un lote de importación de golden set a partir de filas crudas.
   * @param courseId curso propietario del golden set.
   * @param r formato y filas a importar.
   * @param key clave de idempotencia para evitar lotes duplicados.
   * @return 201 Created con el lote creado. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping
  public ResponseEntity<ImportBatchResponse> create(
      @PathVariable UUID courseId,
      @RequestBody ImportRequest r,
      @RequestHeader("Idempotency-Key") UUID key) {
    var a = authForMutation(courseId);
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(
            ImportBatchResponse.from(
                service.create(
                    new GoldenSetImportService.CreateRequest(
                        courseId,
                        r.goldenSetVersionId(),
                        r.format(),
                        r.rows() == null
                            ? null
                            : r.rows().stream().map(GoldenSetImportController::toInternalRow).toList(),
                        key,
                        a.delegatedUserId()))));
  }

  /** Valida un lote de importación, detectando filas con errores de formato
   * datos.
   * @param courseId curso propietario del golden set.
   * @param batchId lote a validar.
   * @return el lote con su resultado de validación. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{batchId}/validate")
  public ImportBatchResponse validate(
      @PathVariable UUID courseId, @PathVariable UUID batchId) {
    authForMutation(courseId);
    return ImportBatchResponse.from(service.validate(courseId, batchId));
  }

  /** Reemplaza el contenido de una fila del lote, para corregir un error.
   * @param courseId curso propietario del golden set.
   * @param batchId lote al que pertenece la fila.
   * @param rowNumber número de la fila a reemplazar.
   * @param p contenido corregido de la fila.
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PatchMapping("/{batchId}/rows/{rowNumber}")
  public void replace(
      @PathVariable UUID courseId,
      @PathVariable UUID batchId,
      @PathVariable int rowNumber,
      @RequestBody JsonNode p) {
    authForMutation(courseId);
    service.replaceRow(courseId, batchId, rowNumber, toInternalRow(p));
  }

  /** Confirma un lote validado, incorporando sus filas como casos del golden
   * set.
   * @param courseId curso propietario del golden set.
   * @param batchId lote a confirmar.
   * @return 201 Created. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{batchId}/commit")
  public ResponseEntity<Void> commit(
      @PathVariable UUID courseId, @PathVariable UUID batchId) {
    var actor = authForMutation(courseId);
    service.commit(courseId, batchId, actor);
    return ResponseEntity.status(HttpStatus.CREATED).build();
  }

  private CallerIdentity authForMutation(UUID c) {
    var a = identity.requirePermittedUserOrService();
    courses.requireCourseMutation(c, a);
    return a;
  }

  /** Traduce una fila del cable snake_case al shape interno camelCase que
   * persiste la capa de aplicación (JSONB sin migrar). Solo se renombran las
   * claves del contrato de caso; el resto se conserva tal cual.
   * @param row fila tal como llegó por HTTP.
   * @return copia de la fila con las claves internas esperadas. */
  private static JsonNode toInternalRow(JsonNode row) {
    if (row == null || !row.isObject()) {
      return row;
    }
    ObjectNode internal = row.deepCopy();
    rename(internal, "reference_scores", "referenceScores");
    rename(internal, "score_justifications", "scoreJustifications");
    return internal;
  }

  private static void rename(ObjectNode node, String wireName, String internalName) {
    JsonNode value = node.remove(wireName);
    if (value != null && !node.has(internalName)) {
      node.set(internalName, value);
    }
  }

  /** @param goldenSetVersionId versión del golden set destino
   * @param format formato de las filas importadas (p. ej. csv/json).
   * @param rows filas crudas a importar. */
  public record ImportRequest(
      @JsonProperty("golden_set_version_id") UUID goldenSetVersionId,
      String format,
      List<JsonNode> rows) { }
}
