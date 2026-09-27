package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.GoldenSetImportService;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.ImportBatch;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.springframework.util.MultiValueMap;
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
   * @param h cabeceras HTTP con la identidad del llamador.
   * @return 201 Created con el lote creado. */
  @PostMapping
  public ResponseEntity<ImportBatch> create(
      @PathVariable UUID courseId,
      @RequestBody ImportRequest r,
      @RequestHeader("Idempotency-Key") UUID key,
      @RequestHeader MultiValueMap<String, String> h) {
    var a = auth(courseId, h);
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(
            service.create(
                new GoldenSetImportService.CreateRequest(
                    courseId,
                    r.goldenSetVersionId(),
                    r.format(),
                    r.rows(),
                    key,
                    a.delegatedUserId())));
  }

  /** Valida un lote de importación, detectando filas con errores de formato
   * datos.
   * @param courseId curso propietario del golden set.
   * @param batchId lote a validar.
   * @param h cabeceras HTTP con la identidad del llamador.
   * @return el lote con su resultado de validación. */
  @PostMapping("/{batchId}/validate")
  public ImportBatch validate(
      @PathVariable UUID courseId, @PathVariable UUID batchId, @RequestHeader MultiValueMap<String, String> h) {
    auth(courseId, h);
    return service.validate(courseId, batchId);
  }

  /** Reemplaza el contenido de una fila del lote, para corregir un error.
   * @param courseId curso propietario del golden set.
   * @param batchId lote al que pertenece la fila.
   * @param rowNumber número de la fila a reemplazar.
   * @param p contenido corregido de la fila.
   * @param h cabeceras HTTP con la identidad del llamador. */
  @PatchMapping("/{batchId}/rows/{rowNumber}")
  public void replace(
      @PathVariable UUID courseId,
      @PathVariable UUID batchId,
      @PathVariable int rowNumber,
      @RequestBody JsonNode p,
      @RequestHeader MultiValueMap<String, String> h) {
    auth(courseId, h);
    service.replaceRow(courseId, batchId, rowNumber, p);
  }

  /** Confirma un lote validado, incorporando sus filas como casos del golden
   * set.
   * @param courseId curso propietario del golden set.
   * @param batchId lote a confirmar.
   * @param h cabeceras HTTP con la identidad del llamador.
   * @return 201 Created. */
  @PostMapping("/{batchId}/commit")
  public ResponseEntity<Void> commit(
      @PathVariable UUID courseId, @PathVariable UUID batchId, @RequestHeader MultiValueMap<String, String> h) {
    auth(courseId, h);
    service.commit(courseId, batchId);
    return ResponseEntity.status(HttpStatus.CREATED).build();
  }

  private CallerIdentity auth(UUID c, MultiValueMap<String, String> h) {
    var a = identity.require(h);
    courses.requireTeacher(c, a, h);
    return a;
  }

  /** @param goldenSetVersionId versión del golden set destino
   * @param format formato de las filas importadas (p. ej. csv/json).
   * @param rows filas crudas a importar. */
  public record ImportRequest(UUID goldenSetVersionId, String format, List<JsonNode> rows) { }
}
