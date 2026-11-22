package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Private, owner-scoped calibration draft routes. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/calibration-drafts")
public class CalibrationDraftController {

  /** Authorization rule for these endpoints. */
  private static final String AUTHZ_PERMISSION_LLM_CALIBRATION_WRITE = "llm.calibration.write";
  /** Number of random hexadecimal characters used in generated draft keys. */
  private static final int DRAFT_KEY_SUFFIX_LENGTH = 25;
  /** Header name for mutation idempotency. */
  private static final String HEADER_IDEMPOTENCY_KEY = "Idempotency-Key";
  /** Header name for request correlation. */
  private static final String HEADER_REQUEST_ID = "X-Request-Id";
  /** Header name for distributed trace context. */
  private static final String HEADER_TRACEPARENT = "traceparent";
  /** JSON property name for challenge target. */
  private static final String JSON_CHALLENGE_ID = "challenge_id";
  /** Query parameter / JSON property name for optimistic revision. */
  private static final String PARAM_REVISION = "revision";

  /** Draft lifecycle use cases. */
  private final CalibrationDraftService drafts;
  /** Trusted gateway identity resolver. */
  private final GoldenSetAuthorization identity;
  /** Course membership policy for mutations. */
  private final CalibrationResourceAuthorization authorization;
  /** Guarda de disponibilidad de IA por cohorte (#prob-curso-sin-ia-sin-llm). */
  private final CourseAiGuard courseAiGuard;

  /** @param draftsParam calibration draft use cases
   * @param identityParam trusted gateway identity resolver
   * @param authorizationParam course membership policy for mutations
   * @param courseAiGuardParam guarda de disponibilidad de IA por cohorte */
  @Autowired
  public CalibrationDraftController(
      CalibrationDraftService draftsParam,
      GoldenSetAuthorization identityParam,
      CalibrationResourceAuthorization authorizationParam,
      CourseAiGuard courseAiGuardParam) {
    this.drafts = draftsParam;
    this.identity = identityParam;
    this.authorization = authorizationParam;
    this.courseAiGuard = courseAiGuardParam;
  }

  /** @param draftsParam calibration draft use cases
   * @param identityParam trusted gateway identity resolver
   * @param authorizationParam course membership policy for mutations */
  public CalibrationDraftController(
      CalibrationDraftService draftsParam,
      GoldenSetAuthorization identityParam,
      CalibrationResourceAuthorization authorizationParam) {
    this(draftsParam, identityParam, authorizationParam, null);
  }

  /* Resuelve la identidad docente y exige permiso de escritura en el curso. */
  private CallerIdentity requireMutationActor(UUID courseId) {
    var actor = identity.requirePermittedUser();
    authorization.requireCourseMutation(courseId, actor);
    return actor;
  }

  /** Creates a partial draft without invoking a model provider.
   * @param courseId curso dueño del borrador.
   * @param request baseline y selección inicial.
   * @param http pedido HTTP, con las cabeceras de idempotencia y correlación.
   * @return 201 con el borrador creado. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CALIBRATION_WRITE,
          legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
              PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping
  public ResponseEntity<DraftResponse> create(
      @PathVariable UUID courseId,
      @Valid @RequestBody CreateDraftRequest request,
      HttpServletRequest http) {
    String requestId = http.getHeader(HEADER_REQUEST_ID);
    String traceparent = http.getHeader(HEADER_TRACEPARENT);
    CallerContext.requireMutationHeaders(http.getHeader(HEADER_IDEMPOTENCY_KEY), requestId);
    var actor = requireMutationActor(courseId);
    var created = drafts.create(courseId, request.challengeId(), request.baseline(),
        request.selection() == null ? null : request.selection().toPort(),
        CallerContext.withCorrelation(actor, requestId, traceparent));
    return ResponseEntity.created(URI.create("/api/llm/courses/" + courseId
        + "/calibration-drafts/" + created.draftId())).body(DraftResponse.from(created));
  }

  /** Reads one draft, hidden from non-owners.
   * @param courseId academic scope
   * @param draftId private draft identifier
   * @param requestId request correlation
   * @param traceparent trace context
   * @return private draft
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/{draftId}")
  public DraftResponse get(
      @PathVariable UUID courseId,
      @PathVariable UUID draftId,
      @RequestHeader(HEADER_REQUEST_ID) String requestId,
      @RequestHeader(value = HEADER_TRACEPARENT, required = false) String traceparent) {
    var actor = CallerContext.withCorrelation(identity.requirePermittedUser(), requestId, traceparent);
    return DraftResponse.from(drafts.get(courseId, draftId, actor));
  }

  /** Returns selected immutable resource identifiers for this draft.
   * @param courseId academic scope
   * @param draftId owner-private draft
   * @param requestId request correlation
   * @param traceparent distributed trace context
   * @return selected resource references
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/{draftId}/resources")
  public DraftResourcesResponse resources(
      @PathVariable UUID courseId, @PathVariable UUID draftId,
      @RequestHeader(HEADER_REQUEST_ID) String requestId,
      @RequestHeader(value = HEADER_TRACEPARENT, required = false) String traceparent) {
    var actor = CallerContext.withCorrelation(identity.requirePermittedUser(), requestId, traceparent);
    drafts.get(courseId, draftId, actor);
    return DraftResourcesResponse.from(drafts.getResourceSelection(draftId, actor));
  }

  /** Replaces draft resource references with optimistic revision control.
   * @param courseId curso dueño del borrador.
   * @param draftId borrador a modificar.
   * @param request recursos y revisión esperada.
   * @param http pedido HTTP, con las cabeceras de idempotencia y correlación.
   * @return el borrador actualizado. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CALIBRATION_WRITE,
          legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
              PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PatchMapping("/{draftId}/resources")
  public DraftResponse updateResources(
      @PathVariable UUID courseId, @PathVariable UUID draftId,
      @Valid @RequestBody ResourceUpdateRequest request,
      HttpServletRequest http) {
    String requestId = http.getHeader(HEADER_REQUEST_ID);
    String traceparent = http.getHeader(HEADER_TRACEPARENT);
    CallerContext.requireMutationHeaders(http.getHeader(HEADER_IDEMPOTENCY_KEY), requestId);
    var actor = CallerContext.withCorrelation(requireMutationActor(courseId), requestId, traceparent);
    CalibrationDraft current = drafts.get(courseId, draftId, actor);
    CalibrationDraft updated = drafts.update(draftId, request.revision(), current.baseline(),
        request.selection() == null ? null : request.selection().toPort(), actor);
    return DraftResponse.from(updated);
  }

  /** Replaces a draft baseline and selections with optimistic revision.
   * @param courseId curso dueño del borrador.
   * @param draftId borrador a modificar.
   * @param request baseline, selección y revisión.
   * @param http pedido HTTP, con las cabeceras de idempotencia y correlación.
   * @return el borrador actualizado. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CALIBRATION_WRITE,
          legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
              PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PatchMapping("/{draftId}")
  public DraftResponse update(
      @PathVariable UUID courseId,
      @PathVariable UUID draftId,
      @Valid @RequestBody UpdateDraftRequest request,
      HttpServletRequest http) {
    String requestId = http.getHeader(HEADER_REQUEST_ID);
    String traceparent = http.getHeader(HEADER_TRACEPARENT);
    CallerContext.requireMutationHeaders(http.getHeader(HEADER_IDEMPOTENCY_KEY), requestId);
    var actor = CallerContext.withCorrelation(requireMutationActor(courseId), requestId, traceparent);
    drafts.get(courseId, draftId, actor);
    return DraftResponse.from(drafts.update(draftId, request.revision(), request.baseline(),
        request.selection() == null ? null : request.selection().toPort(), actor));
  }

  /**
   * @param courseId curso dueño del borrador.
   * @param draftId borrador a modificar.
   * @param file archivo markdown de la skill.
   * @param revision revisión esperada del borrador.
   * @param http pedido HTTP, con las cabeceras de idempotencia y correlación.
   * @return 201 con la versión de skill adjuntada. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CALIBRATION_WRITE,
          legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
              PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping(value = "/{draftId}/skills", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public ResponseEntity<SkillUploadResponse> uploadSkill(
      @PathVariable UUID courseId,
      @PathVariable UUID draftId,
      @RequestParam("file") MultipartFile file,
      @RequestParam(PARAM_REVISION) long revision,
      HttpServletRequest http) {
    String requestId = http.getHeader(HEADER_REQUEST_ID);
    String traceparent = http.getHeader(HEADER_TRACEPARENT);
    CallerContext.requireMutationHeaders(http.getHeader(HEADER_IDEMPOTENCY_KEY), requestId);
    if (file == null || file.isEmpty()) {
      throw LlmErrorCode.SKILL_CONTENT_REJECTED.exception("SKILL_CONTENT_REJECTED");
    }
    String markdown;
    try {
      markdown = new String(file.getBytes(), java.nio.charset.StandardCharsets.UTF_8);
    } catch (java.io.IOException exception) {
      throw LlmErrorCode.SKILL_CONTENT_REJECTED.exception("SKILL_CONTENT_REJECTED", exception);
    }
    var actor = CallerContext.withCorrelation(requireMutationActor(courseId), requestId, traceparent);
    var result = drafts.uploadSkill(new CalibrationDraftService.DraftSkillUploadCommand(
        courseId, draftId, revision, draftSkillKey(draftId), "Draft skill", "", markdown, actor));
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(new SkillUploadResponse(result.skillVersionId(), result.revision()));
  }

  /** Reemplaza la selección de skills del borrador.
   * @param courseId curso dueño
   * @param draftId borrador editable
   * @param request revisión esperada y skills
   * @param http pedido HTTP con las cabeceras de idempotencia y correlación
   * @return borrador actualizado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CALIBRATION_WRITE,
          legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
              PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PutMapping("/{draftId}/skills")
  public DraftResponse replaceSkills(
      @PathVariable UUID courseId,
      @PathVariable UUID draftId,
      @Valid @RequestBody SkillSelectionRequest request,
      HttpServletRequest http) {
    String requestId = http.getHeader(HEADER_REQUEST_ID);
    String traceparent = http.getHeader(HEADER_TRACEPARENT);
    CallerContext.requireMutationHeaders(http.getHeader(HEADER_IDEMPOTENCY_KEY), requestId);
    var actor = CallerContext.withCorrelation(requireMutationActor(courseId), requestId, traceparent);
    drafts.get(courseId, draftId, actor);
    List<CalibrationDraftService.SkillRef> refs = request.skills() == null
        ? List.of()
        : request.skills().stream()
            .map(ref -> new CalibrationDraftService.SkillRef(ref.skillKey(), ref.skillVersionId()))
            .toList();
    return DraftResponse.from(
        drafts.replaceSkills(courseId, draftId, request.revision(), refs, actor));
  }

  /** Selección de skills del borrador con su revisión esperada.
   * @param revision revisión esperada del borrador
   * @param skills skills elegidas, cada una por skill_key o skill_version_id */
  public record SkillSelectionRequest(
      @PositiveOrZero @JsonProperty(PARAM_REVISION) long revision,
      @JsonProperty("skills") List<SkillRefRequest> skills) { }

  /** Una skill elegida: exactamente uno de los dos campos.
   * @param skillKey clave de la skill
   * @param skillVersionId versión exacta */
  public record SkillRefRequest(
      @JsonProperty("skill_key") String skillKey,
      @JsonProperty("skill_version_id") UUID skillVersionId) { }

  private static String draftSkillKey(UUID draftId) {
    String draft = draftId.toString().replace("-", "");
    String unique = UUID.randomUUID().toString().replace("-", "")
        .substring(0, DRAFT_KEY_SUFFIX_LENGTH);
    return "draft-" + draft + "-" + unique;
  }

  /** Starts one calibration run from a complete private draft.
   * @param courseId curso dueño del borrador.
   * @param draftId borrador completo a ejecutar.
   * @param request modelo opcional elegido por el docente.
   * @param http pedido HTTP, con las cabeceras de idempotencia y correlación.
   * @return 202 con la corrida encolada. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CALIBRATION_WRITE,
          legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
              PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/{draftId}/runs")
  public ResponseEntity<ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration.CalibrationRunResponse>
      startRun(
          @PathVariable UUID courseId,
          @PathVariable UUID draftId,
          @RequestBody(required = false) StartRunRequest request,
          HttpServletRequest http) {
    String requestId = http.getHeader(HEADER_REQUEST_ID);
    String traceparent = http.getHeader(HEADER_TRACEPARENT);
    CallerContext.requireMutationHeaders(http.getHeader(HEADER_IDEMPOTENCY_KEY), requestId);
    UUID idempotencyKey = CallerContext.idempotencyKey(http.getHeader(HEADER_IDEMPOTENCY_KEY));
    var actor = CallerContext.withCorrelation(requireMutationActor(courseId), requestId, traceparent);
    if (courseAiGuard != null) {
      courseAiGuard.requireCalibration(courseId, AiCallDomain.PLATFORM);
    }
    var response = request == null || request.deploymentId() == null
        ? drafts.startRun(courseId, draftId, idempotencyKey, actor)
        : drafts.startRun(courseId, draftId, idempotencyKey, actor, request.deploymentId());
    var body = new ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration.CalibrationRunResponse(
        response.id(), response.courseId(), response.stage(), response.state(), response.progress(),
        response.rubricVersionId(), response.goldenSetVersionId(), response.modelDeploymentId(),
        response.maeFinal(), response.maxIndividualError(), response.reason(), response.createdAt(),
        response.finishedAt(), response.failureCode(), response.failureDetail(), response.expirationReason(), draftId, null, null);
    return ResponseEntity.accepted()
        .location(URI.create("/api/llm/courses/" + courseId + "/calibration-runs/" + body.id()))
        .body(body);
  }

  /** Optional model to use when starting a run.
   * @param deploymentId deployment offered to the course */
  public record StartRunRequest(@JsonProperty("deployment_id") UUID deploymentId) { }

  /** Compatibility for callers without a request body.
   * @param courseId course scope
   * @param draftId draft identifier
   * @param http request headers
   * @return queued run */
  public ResponseEntity<ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration.CalibrationRunResponse>
      startRun(UUID courseId, UUID draftId, HttpServletRequest http) {
    return startRun(courseId, draftId, null, http);
  }

  /** Draft create body.
   * @param challengeId optional challenge target
   * @param baseline structured baseline object
   * @param selection optional partial resource selection
   */
  public record CreateDraftRequest(
      @JsonProperty(JSON_CHALLENGE_ID) UUID challengeId,
      @NotBlank @JsonProperty("baseline") String baseline,
      @JsonProperty("selection") DraftSelection selection) { }

  /** Draft update body.
   * @param revision current optimistic revision
   * @param baseline replacement structured baseline
   * @param selection optional replacement selection
   */
  public record UpdateDraftRequest(
      @PositiveOrZero @JsonProperty(PARAM_REVISION) long revision,
      @NotBlank @JsonProperty("baseline") String baseline,
      @JsonProperty("selection") DraftSelection selection) { }

  /** Resource replacement request with optimistic revision.
   * @param revision submitted optimistic revision
   * @param selection replacement resource selection
   */
  public record ResourceUpdateRequest(
      @PositiveOrZero @JsonProperty(PARAM_REVISION) long revision,
      @Valid @JsonProperty("selection") DraftSelection selection) { }

  /** Wire-safe selected immutable resource identifiers.
   * @param rubricVersionId rubric reference
   * @param goldenSetVersionId Golden Set reference
   * @param challengeId optional challenge
   * @param skillVersionIds skill version references
   */
  public record DraftSelection(
      @JsonProperty("rubric_version_id") UUID rubricVersionId,
      @JsonProperty("golden_set_version_id") UUID goldenSetVersionId,
      @JsonProperty(JSON_CHALLENGE_ID) UUID challengeId,
      @JsonProperty("skill_version_ids") List<UUID> skillVersionIds) {
    private ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection toPort() {
      return new ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection(
          rubricVersionId, goldenSetVersionId, challengeId, skillVersionIds);
    }
  }

  /* Safe projection of the caller's own draft. */
  public record DraftResponse(
      @JsonProperty("draft_id") UUID draftId,
      @JsonProperty("course_id") UUID courseId,
      @JsonProperty(JSON_CHALLENGE_ID) UUID challengeId,
      @JsonProperty("target_type") CalibrationDraft.TargetType targetType,
      @JsonProperty(PARAM_REVISION) long revision,
      @JsonProperty("state") String state,
      @JsonProperty("baseline") String baseline,
      @JsonProperty("created_at") java.time.Instant createdAt,
      @JsonProperty("updated_at") java.time.Instant updatedAt) {
    private static DraftResponse from(CalibrationDraft draft) {
      return new DraftResponse(draft.draftId(), draft.courseId(), draft.challengeId(),
          draft.targetType(), draft.revision(), draft.state().name(), draft.baseline(),
          draft.createdAt(), draft.updatedAt());
    }
  }

  /** Response for private selected resource references.
   * @param rubricVersionId rubric reference
   * @param goldenSetVersionId Golden Set reference
   * @param challengeId optional challenge
   * @param skillVersionIds skill version references
   */
  public record DraftResourcesResponse(
      @JsonProperty("rubric_version_id") UUID rubricVersionId,
      @JsonProperty("golden_set_version_id") UUID goldenSetVersionId,
      @JsonProperty(JSON_CHALLENGE_ID) UUID challengeId,
      @JsonProperty("skill_version_ids") List<UUID> skillVersionIds) {
    private static DraftResourcesResponse from(
        ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection selection) {
      return new DraftResourcesResponse(selection.rubricVersionId(), selection.goldenSetVersionId(),
          selection.challengeId(), selection.skillVersionIds());
    }
  }

  /** Reserved response projection for the upload boundary.
   * @param skillVersionId immutable skill version
   * @param revision updated draft revision
   */
  public record SkillUploadResponse(
      @JsonProperty("skill_version_id") UUID skillVersionId,
      @JsonProperty(PARAM_REVISION) long revision) { }

  /** Helper utilities for caller identity and mutation header validation. */
  private static final class CallerContext {
    private static List<Map<String, Object>> missingHeaders(String idempotencyKey, String requestId) {
      List<Map<String, Object>> errors = new ArrayList<>();
      if (idempotencyKey == null || idempotencyKey.isBlank()) {
        errors.add(
            ProblemDetailsFactory.validationError(
                HEADER_IDEMPOTENCY_KEY, LlmErrorCode.VALIDATION_REQUIRED));
      }
      if (requestId == null || requestId.isBlank()) {
        errors.add(
            ProblemDetailsFactory.validationError(HEADER_REQUEST_ID, LlmErrorCode.VALIDATION_REQUIRED));
      }
      return errors;
    }

    private static void requireMutationHeaders(String idempotencyKey, String requestId) {
      if (idempotencyKey == null || idempotencyKey.isBlank() || requestId == null || requestId.isBlank()) {
        throw ProblemDetailsFactory.invalidFields("DRAFT_REQUEST_INVALID", missingHeaders(idempotencyKey, requestId));
      }
    }

    private static UUID idempotencyKey(String raw) {
      try {
        return UUID.fromString(raw);
      } catch (RuntimeException invalid) {
        throw LlmErrorCode.VALIDATION_ERROR.exception("Idempotency-Key inválido", invalid);
      }
    }

    private static CallerIdentity withCorrelation(
        CallerIdentity actor,
        String requestId, String traceparent) {
      return new CallerIdentity(
          actor.serviceId(), actor.delegatedUserId(), requestId, traceparent);
    }
  }
}
