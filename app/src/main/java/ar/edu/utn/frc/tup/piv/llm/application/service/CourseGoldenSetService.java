package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseGoldenSetRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseGoldenSetCasePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseGoldenSetDetailsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseGoldenSetMaintenancePort;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.BaseGoldenSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetView;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetBatchLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Gestiona los golden sets de curso: casos, versiones y publicación. */
@Service
public class CourseGoldenSetService {
  /** Publicación de lanzamiento en curso en este hilo: no expira calibraciones. */
  private static final ThreadLocal<Boolean> LAUNCHING = ThreadLocal.withInitial(() -> Boolean.FALSE);
  /** Corrección de notas en curso en este hilo: no exige cobertura de niveles. */
  private static final ThreadLocal<Boolean> CORRECTING = ThreadLocal.withInitial(() -> Boolean.FALSE);
  /** Tipo de recurso que se informa en los conflictos del golden set. */
  private static final String RESOURCE_TYPE = "goldenSet";
  /** Cantidad mínima de casos para publicar un golden set. */
  private static final int MIN_CASES_TO_PUBLISH = 3;
  /** Cantidad máxima de casos permitida en un golden set. */
  private static final int MAX_CASES = 12;
  /** Plantilla JSON con curso y versión afectados, usada en el detalle de
   * auditoría. */
  private static final String AUDIT_DETAILS_TEMPLATE =
      "{\"courseId\":\"%s\",\"versionId\":\"%s\"}";
  /** Plantilla JSON con sólo el curso afectado, usada en el detalle de
   * auditoría. */
  private static final String AUDIT_COURSE_ONLY_TEMPLATE = "{\"courseId\":\"%s\"}";
  /** Tipo de entidad auditada para operaciones sobre una versión de golden
   * set. */
  private static final String AUDIT_ENTITY_VERSION = "golden-set-version";
  /** Repositorio del golden set por curso. */
  private final CourseGoldenSetRepository goldenSets;
  /** Loads a batch of version details through the application boundary. */
  private final CourseGoldenSetDetailsPort details;
  /** Registro de auditoría de publicación/borrado; puede ser {@code null} en
   * tests. */
  private final AuditRepository audit;
  /** Dispara la expiración de calibraciones cuando se publica una nueva versión;
   * puede ser {@code null} en tests. */
  private final CalibrationExpirationService expirations;
  /** Base copiable y borrado de casos, por el puerto de aplicación. */
  private final CourseGoldenSetMaintenancePort maintenance;
  /** Conteo y alta de casos borrador, por el puerto de aplicación. */
  private final CourseGoldenSetCasePort cases;
  /** Auditoría por el puerto de aplicación; puede ser {@code null} en tests. */
  private final AuditRecordPort auditRecords;
  /** Cobertura de niveles de las altas y publicaciones; nula en tests. */
  private GoldenSetCoverageGate coverage;

  /** @param goldenSetsParam repositorio del golden set por curso
   * @param auditParam registro de auditoría
   * @param expirationsParam servicio de expiración de calibraciones */
  @Autowired
  public CourseGoldenSetService(
      CourseGoldenSetRepository goldenSetsParam,
      AuditRepository auditParam,
      CalibrationExpirationService expirationsParam) {
    this.goldenSets = goldenSetsParam;
    this.details = goldenSetsParam;
    this.audit = auditParam;
    this.expirations = expirationsParam;
    this.maintenance = goldenSetsParam;
    this.cases = goldenSetsParam;
    this.auditRecords = auditParam;
  }

  /** @param coverageParam cobertura de niveles por criterio */
  @Autowired(required = false)
  void setCoverage(GoldenSetCoverageGate coverageParam) {
    this.coverage = coverageParam;
  }

  /** Constructor de conveniencia sin auditoría ni expiración de calibraciones
   * (para tests).
   * @param goldenSetsParam repositorio del golden set por curso */
  public CourseGoldenSetService(CourseGoldenSetRepository goldenSetsParam) {
    this(goldenSetsParam, null, null);
  }

  /** @param courseId id del curso/cohorte
   * @return versiones del golden set del curso */
  @Transactional(readOnly = true)
  public List<CourseGoldenSetView> list(UUID courseId) {
    return goldenSets.list(courseId);
  }

  /** @param courseId curso que copia: solo ve las bases de su organización
   * @return versiones publicadas del Golden Set base que el curso puede copiar */
  @Transactional(readOnly = true)
  public List<BaseGoldenSetVersion> listBaseVersions(UUID courseId) {
    return maintenance.listPublishedPlatformVersions(courseId);
  }

  /** The copied family belongs exclusively to the course; subsequent edits.
   * @param courseId id del curso/cohorte
   * @param baseVersionId versión publicada de la plataforma a copiar
   * @param actor docente que crea la copia
   * @return el nuevo borrador de golden set del curso
   * @throws CodedException si la versión base no existe/no está */
  @Transactional
  public CourseGoldenSetVersion copyFromPublishedBase(
      UUID courseId, UUID baseVersionId, CallerIdentity actor) {
    CourseGoldenSetVersion created;
    try {
      created =
          goldenSets
              .copyPublishedPlatformVersion(courseId, baseVersionId, actor.delegatedUserId())
              .orElseThrow(
                  () ->
                      new CodedException(
                          CatalogCodes.LLM_GOLDEN_SET_BASE_NOT_PUBLISHED,
                          "La versión base no existe o no está publicada"));
    } catch (DuplicateKeyException e) {
      throw new CodedException(
          CatalogCodes.LLM_GOLDEN_SET_ALREADY_EXISTS, "El curso ya posee un Golden Set", e);
    }
    if (audit != null) {
      audit.record(
          "golden_set.copied_from_base",
          AUDIT_ENTITY_VERSION,
          created.id(),
          actor,
          "{\"courseId\":\"%s\",\"baseVersionId\":\"%s\"}".formatted(courseId, baseVersionId));
    }
    return created;
  }

  /** @param courseId id del curso/cohorte
   * @param name nombre del nuevo golden set
   * @param actor docente que crea el borrador
   * @return el borrador de golden set recién creado
   * @throws CodedException si falta el nombre */
  @Transactional
  public CourseGoldenSetVersion createDraft(UUID courseId, String name, CallerIdentity actor) {
    if (name == null || name.isBlank()) {
      throw CatalogCodes.unprocessable(
          "El Golden Set debe tener un nombre", "name", CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    CourseGoldenSetVersion created =
        goldenSets.createDraft(courseId, name.trim(), actor.delegatedUserId());
    if (audit != null) {
      audit.record(
          "golden_set.draft_created",
          AUDIT_ENTITY_VERSION,
          created.id(),
          actor,
          AUDIT_COURSE_ONLY_TEMPLATE.formatted(courseId));
    }
    return created;
  }

  /** Borrador preparado para un pack: sus casos se validan contra esas claves.
   * @param courseId id del curso/cohorte
   * @param name nombre del nuevo golden set
   * @param pack versión del pack y sus claves
   * @param actor docente que crea el borrador
   * @return el borrador preparado */
  @Transactional
  public CourseGoldenSetVersion createPreparedDraft(
      UUID courseId, String name, PreparedFor pack, CallerIdentity actor) {
    CourseGoldenSetVersion created = createDraft(courseId, name, actor);
    if (!maintenance.prepareDraft(courseId, created.id(), pack.rubricVersionId(), pack.dimensionKeys())) {
      throw notDraft("El Golden Set no existe en el curso o ya no es un borrador");
    }
    return created;
  }

  /** @param rubricVersionId pack para el que se prepara el golden set
   * @param dimensionKeys claves del pack */
  public record PreparedFor(UUID rubricVersionId, List<String> dimensionKeys) { }

  /** Agrega un caso anonimizado a un golden set en borrador.
   * @param courseId curso propietario
   * @param versionId versión de golden set
   * @param input caso a agregar
   * @param actor docente solicitante
   * @return resumen del caso creado */
  @Transactional
  public GoldenSetCaseSummary addCase(
      UUID courseId, UUID versionId, GoldenSetCaseInput input, CallerIdentity actor) {
    return add(courseId, versionId, input, actor, true);
  }

  /** Caso de un set ya medido entero: no mide el parcial.
   * @param courseId curso propietario
   * @param versionId versión de golden set
   * @param input caso a agregar
   * @param actor docente solicitante
   * @return resumen del caso creado */
  @Transactional
  public GoldenSetCaseSummary addCaseOfValidatedSet(
      UUID courseId, UUID versionId, GoldenSetCaseInput input, CallerIdentity actor) {
    return add(courseId, versionId, input, actor, false);
  }

  private GoldenSetCaseSummary add(
      UUID courseId, UUID versionId, GoldenSetCaseInput input, CallerIdentity actor, boolean measureCoverage) {
    ReferenceScoreRules.validate(input.referenceScores(), packKeys(courseId, versionId));
    if (cases.countCases(versionId) >= MAX_CASES) {
      throw new GoldenSetSizeException("Un Golden Set admite como máximo doce casos");
    }
    if (measureCoverage && coverage != null) {
      coverage.require(versionId, rubricOf(courseId, versionId),
          GoldenSetCoverageGate.scoresOf(input.referenceScores()));
    }
    GoldenSetCaseInput sanitized =
        new GoldenSetCaseInput(
            RealCaseAnonymizer.anonymize(input.transcript()),
            input.challengeContext(),
            input.metadata() != null
                ? RealCaseAnonymizer.anonymize(input.metadata())
                : input.metadata(),
            actor == null ? input.author() : actor.delegatedUserId().toString(),
            input.referenceScores(),
            input.scoreJustifications(),
            input.scoreSources(),
            input.rehearsalScores(),
            input.rehearsalTeam());
    GoldenSetCaseSummary created =
        cases
            .addDraftCase(courseId, versionId, sanitized)
            .orElseThrow(
                () ->
                    notDraft("El caso sólo puede crearse en un Golden Set borrador del curso"));
    if (auditRecords != null && actor != null) {
      auditRecords.record(
          "golden_set.case_added",
          "golden-set-case",
          created.id(),
          actor,
          AUDIT_DETAILS_TEMPLATE.formatted(courseId, versionId));
    }
    return created;
  }

  /** Punto de entrada compatible para llamados internos sin actor.
   * @param courseId curso propietario
   * @param versionId versión de golden set
   * @param input caso a agregar
   * @return resumen del caso creado */
  @Transactional
  public GoldenSetCaseSummary addCase(UUID courseId, UUID versionId, GoldenSetCaseInput input) {
    return addCase(courseId, versionId, input, null);
  }

  /** Publica; no expira la calibración vigente.
   * @param courseId id del curso/cohorte
   * @param versionId id de la versión de golden set
   * @param actor docente que publica
   * @return aviso de recalibración */
  @Transactional
  public CalibrationExpirationService.RecalibrationNotice publish(
      UUID courseId, UUID versionId, CallerIdentity actor) {
    boolean requireCoverage = !CORRECTING.get();
    int caseCount = goldenSets.countCases(versionId);
    if (caseCount < MIN_CASES_TO_PUBLISH || caseCount > MAX_CASES) {
      throw new GoldenSetSizeException(
          "Para publicar el Golden Set necesitás entre tres y doce casos");
    }
    var version =
        goldenSets
            .findDetail(courseId, versionId)
            .orElseThrow(() -> new ResourceNotFoundException("El Golden Set no existe"));
    if (requireCoverage && coverage != null) {
      coverage.require(versionId, version.preparedForRubricVersionId(), null);
    }
    if (!goldenSets.publishDraft(courseId, versionId)) {
      throw notDraft("El Golden Set no existe en el curso o ya no es un borrador");
    }
    if (audit != null) {
      audit.record(
          "golden_set.published",
          AUDIT_ENTITY_VERSION,
          versionId,
          actor,
          AUDIT_COURSE_ONLY_TEMPLATE.formatted(courseId));
    }
    if (expirations == null || LAUNCHING.get()) {
      return new CalibrationExpirationService.RecalibrationNotice(false);
    }
    return expirations.goldenSetPublished(version.familyId());
  }

  /** Publica el golden set al lanzar una calibración, sin expirar la vigente.
   * @param courseId id del curso/cohorte
   * @param versionId id de la versión de golden set
   * @param actor docente que lanza la calibración */
  @Transactional
  public void publishForCalibration(UUID courseId, UUID versionId, CallerIdentity actor) {
    LAUNCHING.set(Boolean.TRUE);
    try {
      publish(courseId, versionId, actor);
    } finally {
      LAUNCHING.remove();
    }
  }

  /** Publica la versión derivada de corregir notas, sin exigir cobertura de niveles
   * (se sigue exigiendo al lanzar una calibración nueva).
   * @param courseId id del curso/cohorte
   * @param versionId id de la versión derivada
   * @param actor docente que corrige */
  @Transactional
  public void publishCorrection(UUID courseId, UUID versionId, CallerIdentity actor) {
    LAUNCHING.set(Boolean.TRUE);
    CORRECTING.set(Boolean.TRUE);
    try {
      publish(courseId, versionId, actor);
    } finally {
      CORRECTING.remove();
      LAUNCHING.remove();
    }
  }

  /** @param courseId id del curso/cohorte
   * @param versionId id de la versión de golden set
   * @return detalle completo de la versión, con sus casos
   * @throws ResourceNotFoundException si no existe en el curso */
  @Transactional(readOnly = true)
  public GoldenSetDetail get(UUID courseId, UUID versionId) {
    GoldenSetDetail detail = goldenSets
        .findDetail(courseId, versionId)
        .orElseThrow(() -> new ResourceNotFoundException("El Golden Set no existe en el curso"));
    return coverage == null ? detail : detail.withLevelCoverage(coverage.report(detail));
  }

  /** @param courseId id del curso/cohorte
   * @param versionId id de la versión de golden set
   * @return la versión en su estado actual, si existe en el curso y no fue borrada */
  @Transactional(readOnly = true)
  public Optional<CourseGoldenSetVersion> findVersion(UUID courseId, UUID versionId) {
    return details.findVersion(courseId, versionId);
  }

  /** Obtiene varios detalles publicados del curso mediante una lectura agregada.
   * @param courseId curso propietario.
   * @param versionIds versiones solicitadas.
   * @return detalles en el orden de entrada.
   */
  @Transactional(readOnly = true)
  public List<GoldenSetDetail> getDetails(UUID courseId, List<UUID> versionIds) {
    if (versionIds == null
        || versionIds.isEmpty()
        || versionIds.size() > GoldenSetBatchLimits.MAX_VERSION_IDS) {
      throw CatalogCodes.unprocessable(
          "versionIds debe contener entre 1 y 100 versiones",
          "versionIds",
          CatalogCodes.VALIDATION_OUT_OF_RANGE,
          Map.of("min", 1, "max", GoldenSetBatchLimits.MAX_VERSION_IDS));
    }
    if (versionIds.stream().distinct().count() != versionIds.size()) {
      throw CatalogCodes.unprocessable(
          "versionIds no debe contener valores duplicados",
          "versionIds",
          CatalogCodes.VALIDATION_DUPLICATE,
          Map.of());
    }
    List<GoldenSetDetail> versionDetails = details.findDetails(courseId, versionIds);
    if (versionDetails.size() != versionIds.size()) {
      throw new ResourceNotFoundException("Una o más versiones no existen en el curso");
    }
    if (versionDetails.stream().anyMatch(detail -> !"PUBLISHED".equals(detail.state()))) {
      throw new CodedException(
          CatalogCodes.LLM_GOLDEN_SET_VERSIONS_NOT_PUBLISHED,
          "Todas las versiones deben estar publicadas");
    }
    return versionDetails;
  }

  /** @param courseId curso propietario
   * @param versionId versión de golden set
   * @param caseId caso a actualizar
   * @param input contenido actualizado
   * @param actor docente solicitante
   * @return resumen del caso actualizado */
  @Transactional
  public GoldenSetCaseSummary updateCase(
      UUID courseId, UUID versionId, UUID caseId, GoldenSetCaseInput input, CallerIdentity actor) {
    ReferenceScoreRules.validate(input.referenceScores(), packKeys(courseId, versionId));
    GoldenSetCaseInput sanitized =
        new GoldenSetCaseInput(
            RealCaseAnonymizer.anonymize(input.transcript()),
            input.challengeContext(),
            input.metadata() != null
                ? RealCaseAnonymizer.anonymize(input.metadata())
                : input.metadata(),
            actor.delegatedUserId().toString(),
            input.referenceScores(),
            input.scoreJustifications(),
            input.scoreSources(),
            input.rehearsalScores(),
            input.rehearsalTeam());
    GoldenSetCaseSummary updated =
        goldenSets
            .updateDraftCase(courseId, versionId, caseId, sanitized)
            .orElseThrow(
                () ->
                    notDraft("El caso sólo puede editarse en un Golden Set borrador del curso"));
    if (audit != null) {
      audit.record(
          "golden_set.case_updated",
          "golden-set-case",
          caseId,
          actor,
          AUDIT_DETAILS_TEMPLATE.formatted(courseId, versionId));
    }
    return updated;
  }

  /** Quita un caso de un borrador; una versión publicada no se toca.
   * @param courseId curso propietario
   * @param versionId versión de golden set en borrador
   * @param caseId caso a quitar
   * @param actor docente solicitante
   * @throws CodedException si el caso no está en un borrador del curso */
  @Transactional
  public void deleteCase(UUID courseId, UUID versionId, UUID caseId, CallerIdentity actor) {
    if (!maintenance.deleteDraftCase(courseId, versionId, caseId)) {
      throw notDraft("El caso sólo puede quitarse de un Golden Set borrador del curso");
    }
    if (auditRecords != null) {
      auditRecords.record(
          "golden_set.case_deleted",
          "golden-set-case",
          caseId,
          actor,
          AUDIT_DETAILS_TEMPLATE.formatted(courseId, versionId));
    }
  }

  /** @param courseId id del curso/cohorte
   * @param publishedVersionId versión publicada a partir de la cual crear
   * @param actor docente que crea la nueva versión
   * @return el nuevo borrador de golden set
   * @throws CodedException si {@code publishedVersionId} no está */
  @Transactional
  public CourseGoldenSetVersion createNextVersion(
      UUID courseId, UUID publishedVersionId, CallerIdentity actor) {
    CourseGoldenSetVersion created =
        goldenSets
            .createNextDraft(courseId, publishedVersionId, actor.delegatedUserId())
            .orElseThrow(
                () ->
                    CatalogCodes.resourceConflict(
                        CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED,
                        "Solo una versión publicada del curso puede originar una nueva versión",
                        RESOURCE_TYPE));
    if (audit != null) {
      audit.record(
          "golden_set.next_version_created",
          AUDIT_ENTITY_VERSION,
          created.id(),
          actor,
          "{\"courseId\":\"%s\",\"publishedVersionId\":\"%s\"}"
              .formatted(courseId, publishedVersionId));
    }
    return created;
  }

  /** @param courseId id del curso/cohorte
   * @param versionId id de la versión de golden set a eliminar
   * @param actor docente que elimina el borrador
   * @throws CodedException si el golden set ya está en uso */
  @Transactional
  public void deleteUnusedDraft(UUID courseId, UUID versionId, CallerIdentity actor) {
    if (!goldenSets.softDeleteUnusedDraft(courseId, versionId, actor.delegatedUserId())) {
      throw CatalogCodes.resourceConflict(
          CatalogCodes.LLM_RESOURCE_IN_USE,
          "No se puede eliminar: el Golden Set fue publicado, calibrado o está vinculado a un"
              + " desafío, examen o intento.",
          RESOURCE_TYPE);
    }
    if (audit != null) {
      audit.record(
          "golden_set.deleted",
          AUDIT_ENTITY_VERSION,
          versionId,
          actor,
          AUDIT_COURSE_ONLY_TEMPLATE.formatted(courseId));
    }
  }

  private static CodedException notDraft(String detail) {
    return CatalogCodes.resourceConflict(
        CatalogCodes.LLM_RESOURCE_NOT_DRAFT, detail, RESOURCE_TYPE);
  }

  /** @param courseId curso propietario
   * @param versionId versión de golden set
   * @return la rúbrica a la que está preparada la versión, o nulo si no lo está */
  private UUID rubricOf(UUID courseId, UUID versionId) {
    return details.findVersion(courseId, versionId)
        .map(CourseGoldenSetVersion::preparedForRubricVersionId)
        .orElse(null);
  }

  /** @param courseId curso propietario
   * @param versionId versión de golden set
   * @return las claves del pack para el que se derivó la versión, vacías si no
   *     se derivó para ninguno */
  private List<String> packKeys(UUID courseId, UUID versionId) {
    return details.findVersion(courseId, versionId)
        .map(CourseGoldenSetVersion::preparedDimensionKeys)
        .orElse(List.of());
  }

  /** Se lanza cuando {@code referenceScores} está incompleto o alguna dimensión
   * está fuera del rango 0-100. */
  public static class InvalidReferenceScoresException extends RuntimeException {
    /** Versión de serialización, fija porque la clase no persiste estado. */
    private static final long serialVersionUID = 1L;
    /** Dimensión de referencia ausente o fuera de rango. */
    private final String invalidField;

    /** @param fieldParam dimensión de referencia ausente o fuera de rango */
    public InvalidReferenceScoresException(String fieldParam) {
      super(
          "El puntaje de referencia \""
              + fieldParam
              + "\" es obligatorio y debe estar entre 0 y 100");
      this.invalidField = fieldParam;
    }

    /** @return dimensión de referencia ausente o fuera de rango */
    public String field() {
      return invalidField;
    }
  }

  /** Se lanza cuando el golden set no tiene la cantidad de casos exigida (entre
   * 3 y 12). */
  public static class GoldenSetSizeException extends RuntimeException {
    /** Versión de serialización, fija porque la clase no persiste estado. */
    private static final long serialVersionUID = 1L;

    /** @param message detalle de la restricción de tamaño violada */
    public GoldenSetSizeException(String message) {
      super(message);
    }
  }
}
