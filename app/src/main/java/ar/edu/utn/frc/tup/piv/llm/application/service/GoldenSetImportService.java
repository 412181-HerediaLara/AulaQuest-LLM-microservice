package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.GoldenSetImportRequest;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetImportPort;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.ImportBatch;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Importación por lote de casos de golden set desde un archivo cargado. */
@Service
public class GoldenSetImportService {
  /** Puntaje máximo aceptado para una dimensión de referencia. */
  private static final int MAX_REFERENCE_SCORE = 100;
  /** Repositorio de lotes de importación de golden set. */
  private final GoldenSetImportPort imports;
  /** Mapper Jackson usado para parsear las filas al validar el lote. */
  private final ObjectMapper mapper;
  /** Registro de auditoría de commits de importación; puede ser {@code null} en
   * tests. */
  private final AuditRecordPort audit;

  /** @param course curso propietario
   * @param version versión de golden set
   * @param format formato de las filas
   * @param rows filas importadas
   * @param key clave de idempotencia
   * @param actor usuario solicitante */
  public record CreateRequest(
      UUID course,
      UUID version,
      String format,
      List<JsonNode> rows,
      UUID key,
      UUID actor) { }

  /** @param importsParam repositorio de lotes de importación
   * @param mapperParam mapper Jackson para parsear filas
   * @param auditParam registro de auditoría de commits de importación */
  @Autowired
  public GoldenSetImportService(
      GoldenSetImportPort importsParam, ObjectMapper mapperParam, AuditRecordPort auditParam) {
    this.imports = importsParam;
    this.mapper = mapperParam;
    this.audit = auditParam;
  }

  /** Constructor de conveniencia sin auditoría (para tests).
   * @param importsParam repositorio de lotes de importación
   * @param mapperParam mapper Jackson para parsear filas */
  public GoldenSetImportService(GoldenSetImportPort importsParam, ObjectMapper mapperParam) {
    this(importsParam, mapperParam, null);
  }

  /** Crea un lote de importación para un golden set en borrador.
   * @param request solicitud de importación
   * @return lote creado */
  @Transactional
  public ImportBatch create(CreateRequest request) {
    UUID course = request.course();
    UUID version = request.version();
    String format = request.format();
    List<JsonNode> rows = request.rows();
    UUID key = request.key();
    UUID actor = request.actor();
    if (!"JSON".equals(format) && !"CSV".equals(format)) {
      throw CatalogCodes.unprocessable(
          "Formato de importación inválido",
          "format",
          CatalogCodes.VALIDATION_INVALID_VALUE,
          Map.of("allowed", List.of("JSON", "CSV")));
    }
    if (rows == null || rows.isEmpty()) {
      throw CatalogCodes.unprocessable(
          "El lote debe tener filas", "rows", CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    return imports
        .create(
            new GoldenSetImportRequest(
                course,
                version,
                format,
                key,
                actor,
                rows.stream().map(RealCaseAnonymizer::anonymize).toList()))
        .orElseThrow(
            () ->
                CatalogCodes.resourceConflict(
                    CatalogCodes.LLM_RESOURCE_NOT_DRAFT,
                    "El Golden Set no es un borrador del curso",
                    "goldenSet"));
  }

  /** @param course id del curso/cohorte
   * @param batch id del lote de importación
   * @param row número de fila a reemplazar
   * @param payload nuevo contenido de la fila (se anonimiza antes de guardar)
   * @throws CodedException si la fila no puede modificarse (lote */
  @Transactional
  public void replaceRow(UUID course, UUID batch, int row, JsonNode payload) {
    if (!imports.replaceRow(course, batch, row, RealCaseAnonymizer.anonymize(payload))) {
      throw new CodedException(
          CatalogCodes.LLM_IMPORT_ROW_NOT_EDITABLE, "La fila no puede modificarse");
    }
  }

  /** Valida cada fila del lote (transcripción, contexto/autor, puntajes de
   * referencia) y marca el lote como READY o FAILED.
   * @param course id del curso/cohorte
   * @param batch id del lote a validar
   * @return el lote con su estado de validación resultante
   * @throws CodedException si el lote no puede validarse */
  @Transactional
  public ImportBatch validate(UUID course, UUID batch) {
    if (!imports.beginValidation(course, batch)) {
      throw new CodedException(
          CatalogCodes.LLM_IMPORT_BATCH_NOT_VALIDATABLE, "El lote no puede validarse");
    }
    boolean all = true;
    for (var row : imports.rows(course, batch)) {
      String errors;
      try {
        errors = errors(mapper.readTree(row.payload()));
      } catch (Exception e) {
        errors = "[\"invalid-json\"]";
      }
      boolean valid = "[]".equals(errors);
      imports.rowResult(batch, row.rowNumber(), valid, errors);
      all &= valid;
    }
    imports.finishValidation(batch, all);
    return new ImportBatch(batch, null, null, all ? "READY" : "FAILED", 0);
  }

  /** Confirma un lote READY: inserta sus casos en la versión de golden set.
   * @param course id del curso/cohorte
   * @param batch id del lote a confirmar
   * @param actor docente que confirma el lote
   * @throws CodedException si no está READY con filas válidas */
  @Transactional
  public void commit(UUID course, UUID batch, CallerIdentity actor) {
    UUID version =
        imports
            .claimReady(course, batch)
            .orElseThrow(
                () ->
                    new CodedException(
                        CatalogCodes.LLM_IMPORT_BATCH_NOT_READY,
                        "El lote debe estar READY y todas sus filas deben ser válidas"));
    imports.insertCases(batch, version);
    imports.complete(batch);
    if (audit != null && actor != null) {
      audit.record(
          "golden_set.import_committed",
          "golden-set-version",
          version,
          actor,
          "{\"courseId\":\"" + course + "\",\"batchId\":\"" + batch + "\"}");
    }
  }

  /** Punto de entrada compatible para llamados internos sin actor.
   * @param course id del curso/cohorte
   * @param batch id del lote a confirmar
   * @throws CodedException si no está READY con filas válidas */
  @Transactional
  public void commit(UUID course, UUID batch) {
    commit(course, batch, null);
  }

  private String errors(JsonNode p) {
    try {
      if (!p.path("transcript").isArray() || p.path("transcript").isEmpty()) {
        return "[\"transcript\"]";
      }
      for (JsonNode m : p.path("transcript")) {
        if (!("STUDENT".equals(m.path("role").asText()) || "TUTOR".equals(m.path("role").asText()))
            || m.path("content").asText().isBlank()) {
          return "[\"transcript\"]";
        }
      }
      if (!p.path("challengeContext").isObject()
          || p.path("challengeContext").path("statement").asText().isBlank()
          || p.path("author").asText().isBlank()) {
        return "[\"context-or-author\"]";
      }
      JsonNode s = p.path("referenceScores");
      String[] keys = {"AUTONOMY", "CLARITY", "PROGRESSION", "COMPLIANCE", "EFFICIENCY"};
      for (String k : keys) {
        if (!s.path(k).canConvertToInt()
            || s.path(k).asInt() < 0
            || s.path(k).asInt() > MAX_REFERENCE_SCORE) {
          return "[\"referenceScores\"]";
        }
      }
      return "[]";
    } catch (Exception e) {
      return "[\"invalid-json\"]";
    }
  }
}
