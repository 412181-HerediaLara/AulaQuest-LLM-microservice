package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.GoldenSetImportRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.ImportBatch;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Importación por lote de casos de golden set desde un archivo cargado. */
@Service
public class GoldenSetImportService {
  /** Puntaje máximo aceptado para una dimensión de referencia. */
  private static final int MAX_REFERENCE_SCORE = 100;
  /** Repositorio de lotes de importación de golden set. */
  private final GoldenSetImportRepository imports;
  /** Mapper Jackson usado para parsear las filas al validar el lote. */
  private final ObjectMapper mapper;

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
   * @param mapperParam mapper Jackson para parsear filas */
  public GoldenSetImportService(GoldenSetImportRepository importsParam, ObjectMapper mapperParam) {
    this.imports = importsParam;
    this.mapper = mapperParam;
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
      throw new IllegalArgumentException("Formato de importación inválido");
    }
    if (rows == null || rows.isEmpty()) {
      throw new IllegalArgumentException("El lote debe tener filas");
    }
    return imports
        .create(
            new GoldenSetImportRepository.CreateRequest(
                course,
                version,
                format,
                key,
                actor,
                rows.stream().map(RealCaseAnonymizer::anonymize).toList()))
        .orElseThrow(() -> new IllegalStateException("El Golden Set no es un borrador del curso"));
  }

  /** @param course id del curso/cohorte
   * @param batch id del lote de importación
   * @param row número de fila a reemplazar
   * @param payload nuevo contenido de la fila (se anonimiza antes de guardar)
   * @throws IllegalStateException si la fila no puede modificarse (lote */
  @Transactional
  public void replaceRow(UUID course, UUID batch, int row, JsonNode payload) {
    if (!imports.replaceRow(course, batch, row, RealCaseAnonymizer.anonymize(payload))) {
      throw new IllegalStateException("La fila no puede modificarse");
    }
  }

  /** Valida cada fila del lote (transcripción, contexto/autor, puntajes de
   * referencia) y marca el lote como READY o FAILED.
   * @param course id del curso/cohorte
   * @param batch id del lote a validar
   * @return el lote con su estado de validación resultante
   * @throws IllegalStateException si el lote no puede validarse */
  @Transactional
  public ImportBatch validate(UUID course, UUID batch) {
    if (!imports.beginValidation(course, batch)) {
      throw new IllegalStateException("El lote no puede validarse");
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
   * @throws IllegalStateException si no está READY con filas válidas */
  @Transactional
  public void commit(UUID course, UUID batch) {
    UUID version =
        imports
            .claimReady(course, batch)
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "El lote debe estar READY y todas sus filas deben ser válidas"));
    imports.insertCases(batch, version);
    imports.complete(batch);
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
