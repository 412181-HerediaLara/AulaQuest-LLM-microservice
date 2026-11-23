package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationDraftRun;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationLaunchPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort.RunTarget;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.service.GoldenSetCoverageGate;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillManagementService;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftProgress;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftScope;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftTimestamps;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.TargetType;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraftState;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.GoldenSetRules;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillStateMachine;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Service;

/** Calibration draft use cases and authorization-aware selection checks. */
@Service
public class CalibrationDraftService {
  /** Maximum administrator page size. */
  private static final int MAX_ADMIN_PAGE_SIZE = 100;
  /** Maximum administrator reason length. */
  private static final int MAX_ADMIN_REASON_LENGTH = 500;
  /** Maximum accepted baseline JSON length. */
  private static final int MAX_BASELINE_LENGTH = 100_000;
  /** JSON parser used to validate draft baselines. */
  private static final ObjectMapper JSON = new ObjectMapper();
  /** Resource ownership and course membership authorization. */
  private final CalibrationResourceAuthorization authorization;
  /** Persistence boundary for drafts and selections. */
  private final CalibrationDraftPort drafts;
  /** Append-only audit boundary. */
  private final CalibrationAuditPort audit;
  /** Skill creation use case. */
  private final SkillManagementUseCase skills;
  /** Budget policy validation for uploads. */
  private final CalibrationBudgetService budget;
  /** Run dispatch and reproducibility for draft-backed runs. */
  private final CalibrationDraftRunPort runDispatcher;
  /** Versioned skill and effective profile snapshot orchestration. */
  private final ar.edu.utn.frc.tup.piv.llm.application.skill.CalibrationSkillProfileSnapshotService
      skillProfileSnapshots;
  /** Publica al lanzar la rúbrica y el golden set, sin expirar la vigente. */
  private final CalibrationLaunchPort launches;
  /** Reglas del docente: se congelan con la corrida; nulo sin memoria. */
  private CourseEvaluatorRulesPort teacherRules;
  /**
   * Guía base de la organización, congelada con cada corrida; nulo si no está
   * disponible.
   */
  private ar.edu.utn.frc.tup.piv.llm.application.service.baseguide.BaseGuideService baseGuides;
  /** Organización dueña de la corrida, para congelar las reglas; nulo sin memoria. */
  private OrganizationScopeContext organizationScope;
  /** Cobertura de niveles (decisión 13); nula sin memoria. */
  private GoldenSetCoverageGate coverage;

  @org.springframework.beans.factory.annotation.Autowired
  CalibrationDraftService(
      CalibrationResourceAuthorization authorizationParam,
      CalibrationDraftPort draftsParam,
      CalibrationAuditPort auditParam,
      SkillManagementUseCase skillsParam,
      CalibrationBudgetService budgetParam,
      CalibrationDraftRunPort runDispatcherParam,
      CalibrationLaunchSupport launchSupportParam) {
    this.authorization = authorizationParam;
    this.drafts = draftsParam;
    this.audit = auditParam;
    this.skills = skillsParam;
    this.budget = budgetParam;
    this.runDispatcher = runDispatcherParam;
    this.skillProfileSnapshots = launchSupportParam.skillProfileSnapshots();
    this.launches = launchSupportParam.launches();
  }

  /** @param rulesParam reglas del docente a congelar con cada corrida
   * @param scopeParam organización de la operación */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setTeacherRules(CourseEvaluatorRulesPort rulesParam, OrganizationScopeContext scopeParam) {
    this.teacherRules = rulesParam;
    this.organizationScope = scopeParam;
  }

  /** @param guidesParam guía base a congelar con cada corrida */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setBaseGuides(ar.edu.utn.frc.tup.piv.llm.application.service.baseguide.BaseGuideService guidesParam) {
    this.baseGuides = guidesParam;
  }

  /** @param authorizationParam resource authorization
   * @param draftsParam draft lookup
   * @param auditParam audit boundary
   * @param skillsParam skill use case
   * @param budgetParam budget validation
   * @param runDispatcherParam run dispatcher */
  public CalibrationDraftService(CalibrationResourceAuthorization authorizationParam,
      CalibrationDraftPort draftsParam, CalibrationAuditPort auditParam,
      SkillManagementUseCase skillsParam, CalibrationBudgetService budgetParam,
      CalibrationDraftRunPort runDispatcherParam) {
    this(authorizationParam, draftsParam, auditParam, skillsParam, budgetParam,
        runDispatcherParam, new CalibrationLaunchSupport(null, null));
  }

  /** @param coverageParam cobertura de niveles (decisión 13) */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setLevelCoverage(GoldenSetCoverageGate coverageParam) {
    this.coverage = coverageParam;
  }

  /** Creates a private skill and appends its version to an editable draft.
   * @param command immutable upload request
   * @return created version identifier and updated draft revision
   */
  @Transactional
  public DraftSkillUploadResult uploadSkill(DraftSkillUploadCommand command) {
    UUID courseId = command.courseId();
    UUID draftId = command.draftId();
    long expectedRevision = command.expectedRevision();
    String skillKey = command.skillKey();
    String name = command.name();
    String description = command.description();
    String markdown = command.markdown();
    CallerIdentity actor = command.actor();
    CalibrationDraft draft = authorization.requireDraftMutation(courseId, draftId, actor);
    requireEditable(draft);
    if (draft.revision() != expectedRevision) {
      throw new CodedException(
          CatalogCodes.CALIBRATION_DRAFT_REVISION_CONFLICT,
          "Calibration draft revision conflict");
    }
    ResourceSelection current = drafts.findResourceSelection(draftId)
        .orElse(new ResourceSelection(null, null, draft.challengeId(), List.of()));
    budget.validateSkillUpload(courseId, markdown, current.skillVersionIds());
    SkillManagementUseCase.Result created = skills.create(new SkillManagementUseCase.CreateCommand(
        skillKey, name, description, "PRIVATE", markdown, actor.delegatedUserId(), courseId));
    List<UUID> selectedSkills = new java.util.ArrayList<>(current.skillVersionIds());
    selectedSkills.add(created.skillVersionId());
    ResourceSelection updatedSelection = new ResourceSelection(current.rubricVersionId(),
        current.goldenSetVersionId(), current.challengeId(), selectedSkills);
    CalibrationDraft updated = drafts.update(draftId, expectedRevision, draft.baseline(), updatedSelection);
    appendMutation(updated, actor, "DRAFT_SKILL_UPLOADED", null);
    return new DraftSkillUploadResult(created.skillVersionId(), updated.revision());
  }

  /** Response for an atomic draft skill upload; never contains content.
   * @param skillVersionId created immutable skill version
   * @param revision updated draft revision
   */
  public record DraftSkillUploadResult(UUID skillVersionId, long revision) { }

  public record DraftSkillUploadCommand(UUID courseId, UUID draftId, long expectedRevision,
      String skillKey, String name, String description, String markdown, CallerIdentity actor) { }

  /** Reads a draft for its owner and an authorized course teacher.
   * @param courseId expected course scope
   * @param draftId draft identifier
   * @param actor trusted caller identity
   * @return private draft
   */
  public CalibrationDraft get(UUID courseId, UUID draftId, CallerIdentity actor) {
    CalibrationDraft draft = authorization.requireDraftOwner(courseId, draftId, actor);
    appendRead(draft, actor, "DRAFT_READ");
    return draft;
  }

  /** Reads a draft by identifier after checking its owner and stored course.
   * @param draftId draft identifier
   * @param actor trusted caller identity
   * @return private draft
   */
  public CalibrationDraft get(UUID draftId, CallerIdentity actor) {
    CalibrationDraft draft = authorization.requireDraftOwner(draftId, actor);
    appendRead(draft, actor, "DRAFT_READ");
    return draft;
  }

  /** Resolves stored selections and revalidates any challenge against owner.
   * @param draftId draft identifier
   * @param actor trusted caller identity
   * @return selected resource identifiers
   */
  public ResourceSelection getResourceSelection(UUID draftId, CallerIdentity actor) {
    CalibrationDraft draft = authorization.requireDraftOwner(draftId, actor);
    ResourceSelection selection = drafts.findResourceSelection(draftId)
        .orElseThrow(CalibrationResourceAuthorization::notFound);
    appendRead(draft, actor, "DRAFT_RESOURCES_READ");
    return selection;
  }

  /** @param courseId course/cohort scope
   * @param challengeId optional challenge scope
   * @param baseline safe JSON baseline
   * @param selection optional initial selections
   * @param actor trusted caller identity
   * @return persisted private draft */
  public CalibrationDraft create(UUID courseId, UUID challengeId, String baseline,
      ResourceSelection selection, CallerIdentity actor) {
    authorization.requireCourseMutation(courseId, actor);
    TargetType target = challengeId == null ? TargetType.COURSE : TargetType.CHALLENGE;
    validateBaseline(baseline);
    ResourceSelection normalized = normalizeSelection(challengeId, selection);
    Instant now = Instant.now();
    CalibrationDraft draft = new CalibrationDraft(
        new CalibrationDraft.DraftIdentity(UUID.randomUUID(), new DraftScope(courseId, challengeId),
            target, actor.delegatedUserId()),
        new DraftProgress(0, CalibrationDraftState.DRAFT, baseline),
        new DraftTimestamps(now, now, null));
    CalibrationDraft created = drafts.create(draft, normalized);
    appendMutation(created, actor, "DRAFT_CREATED", null);
    return created;
  }

  /**
   * Borrador que creó un pedido de bundle con esa clave de idempotencia.
   *
   * @param courseId curso del pedido
   * @param idempotencyKey clave del pedido
   * @param actor docente que repite el pedido
   * @return identificador del borrador, o vacío si la clave no creó ninguno
   */
  public Optional<UUID> findIdByCreationKey(UUID courseId, UUID idempotencyKey, CallerIdentity actor) {
    authorization.requireCourseMutation(courseId, actor);
    return drafts.findIdByCreationKey(courseId, idempotencyKey);
  }

  /**
   * Huella del cuerpo del pedido que creó el borrador con esa clave.
   *
   * @param courseId curso del pedido
   * @param idempotencyKey clave del pedido
   * @param actor docente que repite el pedido
   * @return huella del pedido original, o vacío si la clave no creó ninguno
   */
  public Optional<String> findCreationRequestHash(UUID courseId, UUID idempotencyKey, CallerIdentity actor) {
    authorization.requireCourseMutation(courseId, actor);
    return drafts.findCreationRequestHash(courseId, idempotencyKey);
  }

  /**
   * Une un borrador recién creado con la clave del pedido que lo creó y
   * con la huella de su cuerpo.
   *
   * @param draftId borrador creado en la misma transacción
   * @param idempotencyKey clave del pedido
   * @param requestHash huella SHA-256 del cuerpo del pedido
   */
  public void bindCreationKey(UUID draftId, UUID idempotencyKey, String requestHash) {
    drafts.bindCreationKey(draftId, idempotencyKey, requestHash);
  }

  /**
   * @param draftId draft identifier
   * @param expectedRevision submitted revision
   * @param baseline safe JSON baseline
   * @param selection replacement selections
   * @param actor trusted caller identity
   * @return updated draft */
  public CalibrationDraft update(UUID draftId, long expectedRevision, String baseline,
      ResourceSelection selection, CallerIdentity actor) {
    CalibrationDraft current = authorization.requireDraftMutation(draftId, actor);
    requireEditable(current);
    validateBaseline(baseline);
    ResourceSelection normalized = selection == null
        ? drafts.findResourceSelection(draftId)
            .orElse(new ResourceSelection(null, null, current.challengeId(), List.of()))
        : normalizeSelection(current.challengeId(), selection);
    if (selection != null) {
      budget.validateSkillSelection(normalized.skillVersionIds());
    }
    CalibrationDraft updated = drafts.update(draftId, expectedRevision, baseline, normalized);
    appendMutation(updated, actor, "DRAFT_UPDATED", null);
    return updated;
  }

  /** @param courseId curso dueño del borrador
   * @param draftId borrador editable
   * @param expectedRevision revisión que conoce el cliente
   * @param refs skills a elegir
   * @param actor docente que modifica
   * @return borrador actualizado */
  @Transactional
  public CalibrationDraft replaceSkills(UUID courseId, UUID draftId, long expectedRevision,
      List<SkillRef> refs, CallerIdentity actor) {
    CalibrationDraft current = authorization.requireDraftMutation(courseId, draftId, actor);
    requireEditable(current);
    if (current.revision() != expectedRevision) {
      throw new CodedException(
          CatalogCodes.CALIBRATION_DRAFT_REVISION_CONFLICT,
          "Calibration draft revision conflict");
    }
    List<UUID> versionIds = new java.util.ArrayList<>();
    for (SkillRef ref : refs == null ? List.<SkillRef>of() : refs) {
      UUID versionId = resolveSkillVersion(ref);
      if (!versionIds.contains(versionId)) {
        versionIds.add(versionId);
      }
    }
    budget.validateSkillSelection(versionIds);
    ResourceSelection selection = drafts.findResourceSelection(draftId)
        .orElse(new ResourceSelection(null, null, current.challengeId(), List.of()));
    CalibrationDraft updated = drafts.update(draftId, expectedRevision, current.baseline(),
        new ResourceSelection(selection.rubricVersionId(), selection.goldenSetVersionId(),
            selection.challengeId(), versionIds));
    appendMutation(updated, actor, "DRAFT_SKILLS_REPLACED", null);
    return updated;
  }

  /** Una skill elegida para el borrador: por clave o por versión exacta.
   * @param skillKey clave de la skill; null si se indica la versión
   * @param skillVersionId versión exacta; null si se indica la clave */
  public record SkillRef(String skillKey, UUID skillVersionId) { }

  private UUID resolveSkillVersion(SkillRef ref) {
    boolean byVersion = ref.skillVersionId() != null;
    boolean byKey = ref.skillKey() != null && !ref.skillKey().isBlank();
    if (byVersion == byKey) {
      throw CatalogCodes.unprocessable(
          "Cada skill se indica por skill_key o por skill_version_id, no por ambos ni ninguno",
          "skills", CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
    }
    if (byVersion) {
      SkillManagementUseCase.Result found = skills.content(ref.skillVersionId());
      if (!SkillStateMachine.canAttach(found.state())) {
        throw CatalogCodes.unprocessable("La versión de skill no está disponible para elegirla",
            "skills", CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
      }
      return found.skillVersionId();
    }
    return skills.versions(ref.skillKey().trim()).stream()
        .filter(version -> SkillStateMachine.canAttach(version.state()))
        .reduce((earlier, later) -> later)
        .map(SkillManagementUseCase.Result::skillVersionId)
        .orElseThrow(() -> new SkillManagementService.SkillNotFoundException("SKILL_NOT_FOUND"));
  }

  /** Marks an editable draft as consumed after a run has been accepted.
   * @param draftId draft identifier
   * @param expectedRevision submitted revision
   * @param actor trusted caller identity
   * @return consumed draft
   */
  public CalibrationDraft consume(UUID draftId, long expectedRevision, CallerIdentity actor) {
    CalibrationDraft current = authorization.requireDraftMutation(draftId, actor);
    requireEditable(current);
    CalibrationDraft consumed = drafts.consume(draftId, expectedRevision);
    appendMutation(consumed, actor, "DRAFT_CONSUMED", null);
    return consumed;
  }

  /** Starts the run of a complete draft.
   * @param courseId course scope
   * @param draftId private draft identifier
   * @param idempotencyKey mutation key
   * @param actor trusted caller
   * @return queued run */
  @Transactional
  public CalibrationDraftRun startRun(
      UUID courseId, UUID draftId, UUID idempotencyKey, CallerIdentity actor) {
    return startRun(courseId, draftId, idempotencyKey, actor, null);
  }

  /** @param courseId course scope
   * @param draftId private draft identifier
   * @param idempotencyKey mutation key
   * @param actor trusted caller
   * @param deploymentId picked candidate; null keeps the default model
   * @return queued run */
  @Transactional
  public CalibrationDraftRun startRun(
      UUID courseId, UUID draftId, UUID idempotencyKey, CallerIdentity actor, UUID deploymentId) {
    CalibrationDraft draft = authorization.requireDraftMutation(courseId, draftId, actor);
    // Un reintento de un borrador ya consumido devuelve la corrida que creó.
    // Buscarla después de exigir "editable" daba un 409.
    var existing = runDispatcher.find(courseId, draftId);
    if (existing.isPresent()) {
      if (deploymentId != null && !deploymentId.equals(existing.get().modelDeploymentId())) {
        throw new CodedException(CatalogCodes.CALIBRATION_DRAFT_RUN_MODEL_MISMATCH,
            "Este borrador ya tiene una corrida con otro modelo");
      }
      return existing.get();
    }
    requireEditable(draft);
    ResourceSelection selection = drafts.findResourceSelection(draftId)
        .orElseThrow(CalibrationDraftService::draftIncomplete);
    if (selection.rubricVersionId() == null || selection.goldenSetVersionId() == null) {
      throw draftIncomplete();
    }
    CalibrationDraftRunPort.DeploymentTarget deployment = deploymentId != null
        ? requireCandidate(courseId, deploymentId)
        : CalibrationModelDefault.of(runDispatcher, courseId)
            .orElseThrow(CalibrationRunAdmission::calibratedProviderUnavailable);
    CalibrationRunAdmission.requireCertifiedCapabilities(budget, draftId, deployment.id());
    int caseCount = runDispatcher.countCases(selection.goldenSetVersionId());
    if (caseCount < GoldenSetRules.MIN_GOLDEN_SET_CASES) {
      throw new CodedException(
          CatalogCodes.LLM_CALIBRATION_GOLDEN_SET_TOO_SMALL,
          "El golden set debe tener al menos "
              + GoldenSetRules.MIN_GOLDEN_SET_CASES + " casos.");
    }
    requireLevelCoverage(selection);
    if (idempotencyKey == null) {
      throw CatalogCodes.unprocessable(
          "IDEMPOTENCY_KEY_REQUIRED", "idempotencyKey", CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    if (launches != null) {
      launches.publishDraftVersions(courseId, selection.rubricVersionId(), selection.goldenSetVersionId(), actor);
    }
    CalibrationDraftRun run = runDispatcher.create(courseId, draftId,
        new RunTarget(
            selection.rubricVersionId(), selection.goldenSetVersionId(), deployment.id()),
        idempotencyKey, actor.delegatedUserId());
    if (draft.challengeId() != null) {
      // La corrida de un desafío rige solo a ese desafío: nunca reemplaza al curso.
      runDispatcher.registerChallengeRun(run.id(), courseId, draft.challengeId(), draftId,
          actor.delegatedUserId());
    }
    prepare(run.id(), courseId, draft, deployment.id(), selection, actor);
    var consumed = drafts.consume(draftId, draft.revision());
    appendMutation(consumed, actor, "DRAFT_CONSUMED", "RUN_QUEUED");
    runDispatcher.recordQueued(run.id(), courseId, draftId, actor);
    return run;
  }

  /** Checks that the course offers the model the teacher picked.
   * @param courseId course scope
   * @param deploymentId picked deployment
   * @return the picked deployment
   * @throws CodedException 422 when the course does not offer it */
  public CalibrationDraftRunPort.DeploymentTarget requireCandidate(UUID courseId, UUID deploymentId) {
    if (!new CalibrationModelChoicesService(runDispatcher).choices(courseId).offers(deploymentId)) {
      throw CatalogCodes.unprocessable("El modelo elegido no es un candidato de calibración", "deployment_id",
          CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
    }
    return new CalibrationDraftRunPort.DeploymentTarget(deploymentId);
  }

  /** Mide la cobertura de niveles del set con la rúbrica del borrador, antes de
   * publicar nada (decisión 13): con seis o más casos sin cobertura, 422.
   * @param selection set y rúbrica del borrador */
  private void requireLevelCoverage(ResourceSelection selection) {
    if (coverage != null && selection.rubricVersionId() != null && selection.goldenSetVersionId() != null) {
      coverage.requireForCalibration(selection.goldenSetVersionId(), selection.rubricVersionId());
    }
  }

  private void prepare(UUID runId, UUID courseId, CalibrationDraft draft, UUID deploymentId,
      ResourceSelection selection, CallerIdentity actor) {
    if (skillProfileSnapshots != null) {
      UUID profileSnapshotId = skillProfileSnapshots.capture(
          new ar.edu.utn.frc.tup.piv.llm.application.skill.CalibrationSkillProfileSnapshotService
              .CaptureCommand(runId, courseId, draft.challengeId(), deploymentId,
                  selection.rubricVersionId(), selection.goldenSetVersionId(),
                  selection.skillVersionIds(), actor.requestId(), actor.traceparent()));
      runDispatcher.bindEffectiveProfile(runId, profileSnapshotId);
    }
    runDispatcher.snapshot(runId);
    // La foto de las reglas del docente se toma en la misma transacción que inicia
    // la corrida: es la que van a ver A, B y el árbitro al certificar y al evaluar.
    if (teacherRules != null && organizationScope != null) {
      teacherRules.snapshotForRun(organizationScope.organizationForWrite(), courseId, runId);
    }
    // Lo mismo con la guía base de la organización: la versión que certifica es
    // la que va a evaluar.
    if (baseGuides != null && organizationScope != null) {
      baseGuides.freezeForRun(organizationScope.organizationForWrite(), runId);
    }
  }

  /** Abandons an editable private draft.
   * @param draftId draft identifier
   * @param expectedRevision submitted revision
   * @param reason optional stable reason code
   * @param actor trusted caller identity
   * @return abandoned draft */
  public CalibrationDraft abandon(UUID draftId, long expectedRevision, String reason, CallerIdentity actor) {
    CalibrationDraft current = authorization.requireDraftMutation(draftId, actor);
    requireEditable(current);
    CalibrationDraft abandoned = drafts.abandon(draftId, expectedRevision);
    appendMutation(abandoned, actor, "DRAFT_ABANDONED", reason);
    return abandoned;
  }

  /** Reads minimized administrator draft metadata.
   * @param page zero-based page
   * @param size bounded page size
   * @param reason mandatory administrative purpose
   * @param actor trusted caller
   * @return metadata page */
  public AdminDraftPage listAdmin(int page, int size, String reason, CallerIdentity actor) {
    validateAdminQuery(page, size, reason);
    long offset = (long) page * size;
    List<CalibrationDraft> draftsPage = drafts.findPage(offset, size);
    long total = drafts.countAll();
    draftsPage.forEach(draft -> appendAdminRead(draft, actor, reason, "ADMIN_DRAFT_READ"));
    return new AdminDraftPage(draftsPage.stream().map(AdminDraft::from).toList(), page, size, total);
  }

  /** Reads one minimized draft metadata record for a confirmed administrator.
   * @param draftId draft identifier
   * @param reason mandatory administrative purpose
   * @param actor trusted caller
   * @return minimized metadata
   */
  public AdminDraft getAdmin(UUID draftId, String reason, CallerIdentity actor) {
    validateAdminQuery(0, 1, reason);
    CalibrationDraft draft = drafts.findById(draftId).orElseThrow(CalibrationResourceAuthorization::notFound);
    appendAdminRead(draft, actor, reason, "ADMIN_DRAFT_READ");
    return AdminDraft.from(draft);
  }

  private static void validateAdminQuery(int page, int size, String reason) {
    if (page < 0) {
      throw adminQueryInvalid("page", CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("min", 0));
    }
    if (size < 1 || size > MAX_ADMIN_PAGE_SIZE) {
      throw adminQueryInvalid(
          "size", CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("min", 1, "max", MAX_ADMIN_PAGE_SIZE));
    }
    if (reason == null || reason.isBlank()) {
      throw adminQueryInvalid("reason", CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    if (reason.length() > MAX_ADMIN_REASON_LENGTH) {
      throw adminQueryInvalid(
          "reason", CatalogCodes.VALIDATION_TOO_LONG, Map.of("max", MAX_ADMIN_REASON_LENGTH));
    }
  }

  private static CodedException adminQueryInvalid(
      String field, String fieldCode, Map<String, Object> params) {
    return CatalogCodes.unprocessable("Administrative draft query is invalid", field, fieldCode, params);
  }

  private static CodedException draftIncomplete() {
    return new CodedException(CatalogCodes.LLM_CALIBRATION_DRAFT_INCOMPLETE, "DRAFT_INCOMPLETE");
  }

  private void appendAdminRead(CalibrationDraft draft, CallerIdentity actor, String reason, String action) {
    audit.append(new CalibrationAuditPort.AuditEvent(UUID.randomUUID(), new CalibrationAuditPort.AuditMetadata(
        new CalibrationAuditPort.AuditScope(draft.courseId(), draft.challengeId(), null),
        new CalibrationAuditPort.AuditActor(actor.delegatedUserId(), "ADMIN"),
        new CalibrationAuditPort.AuditAction(action, reason.trim()),
        new CalibrationAuditPort.AuditCorrelation(actor.requestId(), actor.traceparent()),
        new CalibrationAuditPort.AuditEvidence(
            new CalibrationAuditPort.AuditIntegrity(CalibrationAuditPort.MIN_EVENT_VERSION, null),
            Map.of("draftId", draft.draftId().toString()), Instant.now()))));
  }

  public record AdminDraft(UUID draftId, UUID courseId, UUID challengeId,
      String targetType, long revision, String state, Instant createdAt, Instant updatedAt) {
    private static AdminDraft from(CalibrationDraft draft) {
      return new AdminDraft(draft.draftId(), draft.courseId(), draft.challengeId(),
          draft.targetType().name(), draft.revision(), draft.state().name(), draft.createdAt(), draft.updatedAt());
    }
  }

  /** Paged minimized administrative draft metadata.
   * @param items metadata records for this page
   * @param page zero-based page number
   * @param size page size
   * @param totalElements total number of drafts
   */
  public record AdminDraftPage(List<AdminDraft> items, int page, int size, long totalElements) { }

  private static ResourceSelection normalizeSelection(UUID challengeId, ResourceSelection selection) {
    ResourceSelection value = selection == null
        ? new ResourceSelection(null, null, challengeId, List.of()) : selection;
    if (value.challengeId() != null && !value.challengeId().equals(challengeId)) {
      throw CatalogCodes.unprocessable(
          "Draft challenge selection does not match its scope",
          "selection", CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
    }
    if (challengeId != null && value.challengeId() == null) {
      return new ResourceSelection(value.rubricVersionId(), value.goldenSetVersionId(),
          challengeId, value.skillVersionIds());
    }
    return value;
  }

  private static void validateBaseline(String baseline) {
    if (baseline == null || baseline.isBlank() || baseline.length() > MAX_BASELINE_LENGTH) {
      throw baselineInvalid(null);
    }
    try {
      JsonNode value = JSON.readTree(baseline);
      if (value == null || !value.isObject()) {
        throw baselineInvalid(null);
      }
    } catch (java.io.IOException unreadable) {
      throw baselineInvalid(unreadable);
    }
  }

  private static CodedException baselineInvalid(Throwable cause) {
    return CatalogCodes.unprocessable(
        "Calibration draft baseline must be a JSON object",
        "baseline", CatalogCodes.VALIDATION_INVALID_FORMAT, Map.of(), cause);
  }

  private static void requireEditable(CalibrationDraft draft) {
    if (draft.state() != CalibrationDraftState.DRAFT) {
      throw new CodedException(
          CatalogCodes.LLM_CALIBRATION_DRAFT_NOT_EDITABLE, "Calibration draft is no longer editable");
    }
  }

  private void appendMutation(CalibrationDraft draft, CallerIdentity actor, String action, String reason) {
    audit.append(new CalibrationAuditPort.AuditEvent(UUID.randomUUID(), new CalibrationAuditPort.AuditMetadata(
        new CalibrationAuditPort.AuditScope(draft.courseId(), draft.challengeId(), null),
        new CalibrationAuditPort.AuditActor(actor.delegatedUserId(), "TEACHER"),
        new CalibrationAuditPort.AuditAction(action, reason),
        new CalibrationAuditPort.AuditCorrelation(actor.requestId(), actor.traceparent()),
        new CalibrationAuditPort.AuditEvidence(
            new CalibrationAuditPort.AuditIntegrity(CalibrationAuditPort.MIN_EVENT_VERSION, null),
            Map.of("draftId", draft.draftId().toString(), "revision", Long.toString(draft.revision())),
            Instant.now()))));
  }

  private void appendRead(CalibrationDraft draft, CallerIdentity actor, String action) {
    audit.append(new CalibrationAuditPort.AuditEvent(
        UUID.randomUUID(),
        new CalibrationAuditPort.AuditMetadata(
            new CalibrationAuditPort.AuditScope(draft.courseId(), draft.challengeId(), null),
            new CalibrationAuditPort.AuditActor(actor.delegatedUserId(), "TEACHER"),
            new CalibrationAuditPort.AuditAction(action, null),
            new CalibrationAuditPort.AuditCorrelation(actor.requestId(), actor.traceparent()),
            new CalibrationAuditPort.AuditEvidence(
                new CalibrationAuditPort.AuditIntegrity(CalibrationAuditPort.MIN_EVENT_VERSION, null),
                Map.of("draftId", draft.draftId().toString()), Instant.now()))));
  }

}
