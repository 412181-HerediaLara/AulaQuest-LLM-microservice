package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PlatformGoldenSetPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService.GoldenSetSizeException;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService.InvalidReferenceScoresException;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetView;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Golden set institucional del admin (2026-10-24): el que calibra el perfil
 * institucional y el que los cursos copian como base. Mismas reglas que el de
 * curso (3 a 12 casos, puntajes de 0 a 100), más una: los puntajes son de las
 * cinco dimensiones institucionales, porque la rúbrica de plataforma es fija. */
@Service
public class PlatformGoldenSetService {
  /** Recurso que se informa en los conflictos. */
  private static final String RESOURCE_TYPE = "goldenSet";
  /** Casos mínimos para publicar. */
  private static final int MIN_CASES_TO_PUBLISH = 3;
  /** Casos máximos de una versión. */
  private static final int MAX_CASES = 12;
  /** Dimensiones de la rúbrica institucional, que todo caso puntúa. */
  private static final Set<String> INSTITUTIONAL_DIMENSIONS =
      Stream.of(Dimension.values()).map(Dimension::name).collect(Collectors.toUnmodifiableSet());
  /** Largo máximo del nombre: {@code golden_set_families.name} es VARCHAR(160). */
  private static final int MAX_NAME_LENGTH = 160;
  /** Versión que no existe o no es institucional. */
  private static final String NOT_FOUND = "El Golden Set institucional no existe";
  /** Detalle de auditoría de una versión. */
  private static final String AUDIT_VERSION = "{\"scope\":\"PLATFORM\",\"versionId\":\"%s\"}";
  /** Entidad auditada en las operaciones sobre una versión. */
  private static final String AUDIT_ENTITY_VERSION = "golden-set-version";
  /** Entidad auditada en las operaciones sobre un caso. */
  private static final String AUDIT_ENTITY_CASE = "golden-set-case";
  /** Golden sets de alcance plataforma. */
  private final PlatformGoldenSetPort goldenSets;
  /** Auditoría; nula en tests. */
  private final AuditRecordPort audit;
  /** Avisa si hay que recalibrar; nulo en tests. */
  private final CalibrationExpirationService expirations;
  /** Cobertura de niveles por criterio de las altas y publicaciones; nula en tests. */
  private final GoldenSetCoverageGate coverage;

  /** @param goldenSetsParam golden sets de alcance plataforma
   * @param auditParam auditoría
   * @param expirationsParam expiración de calibraciones
   * @param coverageParam cobertura de niveles por criterio */
  @Autowired
  public PlatformGoldenSetService(PlatformGoldenSetPort goldenSetsParam,
      AuditRecordPort auditParam, CalibrationExpirationService expirationsParam,
      GoldenSetCoverageGate coverageParam) {
    this.goldenSets = goldenSetsParam;
    this.audit = auditParam;
    this.expirations = expirationsParam;
    this.coverage = coverageParam;
  }

  /** Sin cobertura de niveles, para tests que no la ejercen.
   * @param goldenSetsParam golden sets de alcance plataforma
   * @param auditParam auditoría
   * @param expirationsParam expiración de calibraciones */
  public PlatformGoldenSetService(PlatformGoldenSetPort goldenSetsParam,
      AuditRecordPort auditParam, CalibrationExpirationService expirationsParam) {
    this(goldenSetsParam, auditParam, expirationsParam, null);
  }

  /** Sin auditoría ni expiración, para tests.
   * @param goldenSetsParam golden sets de alcance plataforma */
  public PlatformGoldenSetService(PlatformGoldenSetPort goldenSetsParam) {
    this(goldenSetsParam, null, null, null);
  }

  /** @return las versiones institucionales con sus casos */
  @Transactional(readOnly = true)
  public List<CourseGoldenSetView> list() {
    return goldenSets.list();
  }

  /** @param name nombre del golden set
   * @param actor admin que lo crea
   * @return el borrador nuevo
   * @throws CodedException si falta el nombre, es muy largo (422) o ya hay un
   *     golden set institucional con ese nombre (409) */
  @Transactional
  public CourseGoldenSetVersion createDraft(String name, CallerIdentity actor) {
    if (name == null || name.isBlank()) {
      throw CatalogCodes.unprocessable(
          "El Golden Set debe tener un nombre", "name", CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    String trimmed = name.trim();
    if (trimmed.length() > MAX_NAME_LENGTH) {
      throw CatalogCodes.unprocessable("El nombre admite como máximo 160 caracteres", "name",
          CatalogCodes.VALIDATION_TOO_LONG, Map.of("max", MAX_NAME_LENGTH));
    }
    CourseGoldenSetVersion created = goldenSets.createDraft(trimmed, actor.delegatedUserId())
        .orElseThrow(() -> new CodedException(CatalogCodes.LLM_GOLDEN_SET_ALREADY_EXISTS,
            "Ya hay un Golden Set institucional con ese nombre"));
    record("golden_set.draft_created", AUDIT_ENTITY_VERSION, created.id(), actor, created.id());
    return created;
  }

  /** Borrador cuyos casos puntúan las claves de una plantilla de 1..N dimensiones.
   * @param name nombre de la familia nueva
   * @param rubricVersionId plantilla institucional
   * @param dimensionKeys claves de la plantilla
   * @param actor admin que lo crea
   * @return el borrador preparado */
  @Transactional
  public CourseGoldenSetVersion createPreparedDraft(String name, UUID rubricVersionId, List<String> dimensionKeys,
      CallerIdentity actor) {
    CourseGoldenSetVersion created = createDraft(name, actor);
    if (!goldenSets.prepareDraft(created.id(), rubricVersionId, dimensionKeys)) {
      throw notDraft("El Golden Set institucional ya no es un borrador");
    }
    return created;
  }

  /** @param versionId borrador preparado
   * @param dimensionKeys claves de su plantilla
   * @param input caso a agregar
   * @param actor admin
   * @return el caso agregado */
  @Transactional
  public GoldenSetCaseSummary addPreparedCase(UUID versionId, List<String> dimensionKeys, GoldenSetCaseInput input,
      CallerIdentity actor) {
    ReferenceScoreRules.validate(input.referenceScores(), dimensionKeys);
    if (goldenSets.countCases(versionId) >= MAX_CASES) {
      throw new GoldenSetSizeException("Un Golden Set admite como máximo doce casos");
    }
    requireCoverage(versionId, GoldenSetCoverageGate.scoresOf(input.referenceScores()));
    GoldenSetCaseSummary created = goldenSets.addDraftCase(versionId, sanitized(input, actor))
        .orElseThrow(() -> notDraft("El caso sólo puede crearse en un Golden Set institucional borrador"));
    record("golden_set.case_added", AUDIT_ENTITY_CASE, created.id(), actor, versionId);
    return created;
  }

  /** @param versionId versión institucional
   * @return su detalle con los casos
   * @throws ResourceNotFoundException si no existe */
  @Transactional(readOnly = true)
  public GoldenSetDetail get(UUID versionId) {
    GoldenSetDetail detail = goldenSets.findDetail(versionId)
        .orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
    return coverage == null ? detail : detail.withLevelCoverage(coverage.report(detail));
  }

  /** @param versionId borrador institucional
   * @param input caso a agregar
   * @param actor admin
   * @return el caso agregado
   * @throws ResourceNotFoundException si la versión no existe
   * @throws GoldenSetSizeException si ya tiene doce casos */
  @Transactional
  public GoldenSetCaseSummary addCase(UUID versionId, GoldenSetCaseInput input, CallerIdentity actor) {
    validateScores(input.referenceScores());
    requireVersion(versionId);
    if (goldenSets.countCases(versionId) >= MAX_CASES) {
      throw new GoldenSetSizeException("Un Golden Set admite como máximo doce casos");
    }
    requireCoverage(versionId, GoldenSetCoverageGate.scoresOf(input.referenceScores()));
    GoldenSetCaseSummary created = goldenSets.addDraftCase(versionId, sanitized(input, actor))
        .orElseThrow(() -> notDraft("El caso sólo puede crearse en un Golden Set institucional borrador"));
    record("golden_set.case_added", AUDIT_ENTITY_CASE, created.id(), actor, versionId);
    return created;
  }

  /** @param versionId borrador institucional
   * @param caseId caso a actualizar
   * @param input contenido nuevo
   * @param actor admin
   * @return el caso actualizado
   * @throws ResourceNotFoundException si la versión no existe */
  @Transactional
  public GoldenSetCaseSummary updateCase(
      UUID versionId, UUID caseId, GoldenSetCaseInput input, CallerIdentity actor) {
    validateScores(input.referenceScores());
    requireVersion(versionId);
    GoldenSetCaseSummary updated = goldenSets.updateDraftCase(versionId, caseId, sanitized(input, actor))
        .orElseThrow(() -> notDraft("El caso sólo puede editarse en un Golden Set institucional borrador"));
    record("golden_set.case_updated", AUDIT_ENTITY_CASE, caseId, actor, versionId);
    return updated;
  }

  /** @param versionId borrador institucional
   * @param caseId caso a quitar
   * @param actor admin
   * @throws ResourceNotFoundException si la versión no existe
   * @throws CodedException si el caso no está en un borrador institucional */
  @Transactional
  public void deleteCase(UUID versionId, UUID caseId, CallerIdentity actor) {
    requireVersion(versionId);
    if (!goldenSets.deleteDraftCase(versionId, caseId)) {
      throw notDraft("El caso sólo puede quitarse de un Golden Set institucional borrador");
    }
    record("golden_set.case_deleted", AUDIT_ENTITY_CASE, caseId, actor, versionId);
  }

  /** Publica el borrador sin expirar las corridas vigentes, igual que en un curso.
   * @param versionId borrador institucional
   * @param actor admin
   * @return aviso; {@code required} si hay que recalibrar
   * @throws GoldenSetSizeException si no tiene entre tres y doce casos */
  @Transactional
  public CalibrationExpirationService.RecalibrationNotice publish(UUID versionId, CallerIdentity actor) {
    GoldenSetDetail version = get(versionId);
    int cases = version.cases().size();
    if (cases < MIN_CASES_TO_PUBLISH || cases > MAX_CASES) {
      throw new GoldenSetSizeException("Para publicar el Golden Set necesitás entre tres y doce casos");
    }
    requireCoverage(versionId, null);
    if (!goldenSets.publishDraft(versionId)) {
      throw notDraft("El Golden Set institucional ya no es un borrador");
    }
    record("golden_set.published", AUDIT_ENTITY_VERSION, versionId, actor, versionId);
    if (expirations == null) {
      return new CalibrationExpirationService.RecalibrationNotice(false);
    }
    return expirations.goldenSetPublished(version.familyId());
  }

  /** @param publishedVersionId versión publicada de la que se parte
   * @param actor admin
   * @return el borrador nuevo con los casos copiados
   * @throws CodedException si la versión no está publicada */
  @Transactional
  public CourseGoldenSetVersion createNextVersion(UUID publishedVersionId, CallerIdentity actor) {
    CourseGoldenSetVersion created = goldenSets.createNextDraft(publishedVersionId, actor.delegatedUserId())
        .orElseThrow(() -> CatalogCodes.resourceConflict(CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED,
            "Solo una versión institucional publicada puede originar una nueva versión", RESOURCE_TYPE));
    record("golden_set.next_version_created", AUDIT_ENTITY_VERSION, created.id(), actor, publishedVersionId);
    return created;
  }

  /** @param versionId borrador institucional
   * @param actor admin
   * @throws CodedException si se publicó o alguna corrida lo usó
   * @throws ResourceNotFoundException si no es un Golden Set de la organización */
  @Transactional
  public void deleteUnusedDraft(UUID versionId, CallerIdentity actor) {
    if (goldenSets.findVersion(versionId).isEmpty()) {
      throw new ResourceNotFoundException(NOT_FOUND);
    }
    if (!goldenSets.softDeleteUnusedDraft(versionId, actor.delegatedUserId())) {
      throw CatalogCodes.resourceConflict(CatalogCodes.LLM_RESOURCE_IN_USE,
          "No se puede eliminar: el Golden Set fue publicado o alguna calibración lo usó", RESOURCE_TYPE);
    }
    record("golden_set.deleted", AUDIT_ENTITY_VERSION, versionId, actor, versionId);
  }

  // Los puntajes de un caso institucional son exactamente las cinco dimensiones
  // de la rúbrica de plataforma: un caso con otras claves no calibra esa
  // rúbrica.
  private static void validateScores(JsonNode scores) {
    ReferenceScoreRules.validate(scores, List.of());
    Set<String> keys = new HashSet<>();
    scores.fieldNames().forEachRemaining(keys::add);
    if (!keys.equals(INSTITUTIONAL_DIMENSIONS)) {
      throw new InvalidReferenceScoresException("referenceScores");
    }
  }

  private static GoldenSetCaseInput sanitized(GoldenSetCaseInput input, CallerIdentity actor) {
    return new GoldenSetCaseInput(
        RealCaseAnonymizer.anonymize(input.transcript()),
        input.challengeContext(),
        input.metadata() == null ? null : RealCaseAnonymizer.anonymize(input.metadata()),
        actor.delegatedUserId().toString(),
        input.referenceScores(),
        input.scoreJustifications());
  }

  // Una versión que no existe (o es de un curso) es 404, no "no es borrador"
  // (409).
  private void requireVersion(UUID versionId) {
    if (goldenSets.findVersion(versionId).isEmpty()) {
      throw new ResourceNotFoundException(NOT_FOUND);
    }
  }

  /** Exige la cobertura de niveles si la versión está preparada para una rúbrica.
   * @param versionId versión institucional en borrador
   * @param added nota del caso que se agrega, o nulo si se publica
   * @throws GoldenSetCoverageException si falta cobertura con seis o más casos */
  private void requireCoverage(UUID versionId, Map<String, Integer> added) {
    if (coverage == null) {
      return;
    }
    UUID rubricVersionId = goldenSets.findVersion(versionId)
        .map(CourseGoldenSetVersion::preparedForRubricVersionId).orElse(null);
    coverage.require(versionId, rubricVersionId, added);
  }

  private static CodedException notDraft(String detail) {
    return CatalogCodes.resourceConflict(CatalogCodes.LLM_RESOURCE_NOT_DRAFT, detail, RESOURCE_TYPE);
  }

  private void record(String action, String entity, UUID resourceId, CallerIdentity actor, UUID versionId) {
    if (audit != null) {
      audit.record(action, entity, resourceId, actor, AUDIT_VERSION.formatted(versionId));
    }
  }
}
