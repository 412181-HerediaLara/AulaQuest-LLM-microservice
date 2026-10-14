package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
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
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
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
@SuppressWarnings("PMD.CommentSize")
public class CalibrationDraftController {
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

  /** @param draftsParam calibration draft use cases
   * @param identityParam trusted gateway identity resolver
   * @param authorizationParam course membership policy for mutations */
  public CalibrationDraftController(
      CalibrationDraftService draftsParam,
      GoldenSetAuthorization identityParam,
      CalibrationResourceAuthorization authorizationParam) {
    this.drafts = draftsParam;
    this.identity = identityParam;
    this.authorization = authorizationParam;
  }

  /** Resuelve la identidad del docente y exige permiso de escritura en el curso antes de mutar.
   * @param courseId curso sobre el que se muta.
   * @return identidad del docente con permiso de escritura.
   */
  private CallerIdentity requireMutationActor(UUID courseId) {
    var actor = identity.requireHumanTeacher();
    authorization.requireCourseMutation(courseId, actor);
    return actor;
  }

  /** Creates a partial draft without invoking a model provider.
   * @param courseId academic scope
   * @param request request payload
   * @param idempotencyKey mutation correlation key
   * @param requestId request correlation header
   * @param traceparent optional W3C trace context
   * @return created draft and location
   */
  @PostMapping
  public ResponseEntity<DraftResponse> create(
      @PathVariable UUID courseId,
      @Valid @RequestBody CreateDraftRequest request,
      @RequestHeader(HEADER_IDEMPOTENCY_KEY) String idempotencyKey,
      @RequestHeader(HEADER_REQUEST_ID) String requestId,
      @RequestHeader(value = HEADER_TRACEPARENT, required = false) String traceparent) {
    CallerContext.requireMutationHeaders(idempotencyKey, requestId);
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
  @GetMapping("/{draftId}")
  public DraftResponse get(
      @PathVariable UUID courseId,
      @PathVariable UUID draftId,
      @RequestHeader(HEADER_REQUEST_ID) String requestId,
      @RequestHeader(value = HEADER_TRACEPARENT, required = false) String traceparent) {
    var actor = CallerContext.withCorrelation(identity.requireHumanTeacher(), requestId, traceparent);
    return DraftResponse.from(drafts.get(courseId, draftId, actor));
  }

  /** Returns selected immutable resource identifiers for this draft.
   * @param courseId academic scope
   * @param draftId owner-private draft
   * @param requestId request correlation
   * @param traceparent distributed trace context
   * @return selected resource references
   */
  @GetMapping("/{draftId}/resources")
  public DraftResourcesResponse resources(
      @PathVariable UUID courseId, @PathVariable UUID draftId,
      @RequestHeader(HEADER_REQUEST_ID) String requestId,
      @RequestHeader(value = HEADER_TRACEPARENT, required = false) String traceparent) {
    var actor = CallerContext.withCorrelation(identity.requireHumanTeacher(), requestId, traceparent);
    drafts.get(courseId, draftId, actor);
    return DraftResourcesResponse.from(drafts.getResourceSelection(draftId, actor));
  }

  /** Replaces draft resource references with optimistic revision control.
   * @param courseId academic scope
   * @param draftId owner-private draft
   * @param request resource selection and revision
   * @param idempotencyKey mutation key
   * @param requestId request correlation
   * @param traceparent trace context
   * @return updated draft
   */
  @PatchMapping("/{draftId}/resources")
  public DraftResponse updateResources(
      @PathVariable UUID courseId, @PathVariable UUID draftId,
      @Valid @RequestBody ResourceUpdateRequest request,
      @RequestHeader(HEADER_IDEMPOTENCY_KEY) String idempotencyKey,
      @RequestHeader(HEADER_REQUEST_ID) String requestId,
      @RequestHeader(value = HEADER_TRACEPARENT, required = false) String traceparent) {
    CallerContext.requireMutationHeaders(idempotencyKey, requestId);
    var actor = CallerContext.withCorrelation(requireMutationActor(courseId), requestId, traceparent);
    CalibrationDraft current = drafts.get(courseId, draftId, actor);
    CalibrationDraft updated = drafts.update(draftId, request.revision(), current.baseline(),
        request.selection() == null ? null : request.selection().toPort(), actor);
    return DraftResponse.from(updated);
  }

  /** Replaces a draft baseline and selections with optimistic revision.
   * @param courseId academic scope
   * @param draftId private draft identifier
   * @param request update body
   * @param idempotencyKey mutation key
   * @param requestId request correlation
   * @param traceparent trace context
   * @return updated draft
   */
  @PatchMapping("/{draftId}")
  public DraftResponse update(
      @PathVariable UUID courseId,
      @PathVariable UUID draftId,
      @Valid @RequestBody UpdateDraftRequest request,
      @RequestHeader(HEADER_IDEMPOTENCY_KEY) String idempotencyKey,
      @RequestHeader(HEADER_REQUEST_ID) String requestId,
      @RequestHeader(value = HEADER_TRACEPARENT, required = false) String traceparent) {
    CallerContext.requireMutationHeaders(idempotencyKey, requestId);
    var actor = CallerContext.withCorrelation(requireMutationActor(courseId), requestId, traceparent);
    drafts.get(courseId, draftId, actor);
    return DraftResponse.from(drafts.update(draftId, request.revision(), request.baseline(),
        request.selection() == null ? null : request.selection().toPort(), actor));
  }

  /** Sanitizes and attaches an uploaded skill to the draft atomically.
   * @param courseId academic scope
   * @param draftId owner-private draft
   * @param file uploaded skill
   * @param revision optimistic revision
   * @param idempotencyKey mutation key
   * @param requestId request correlation
   * @param traceparent trace context
   * @return skill version reference and new draft revision
   */
  @PostMapping(value = "/{draftId}/skills", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public ResponseEntity<SkillUploadResponse> uploadSkill(
      @PathVariable UUID courseId,
      @PathVariable UUID draftId,
      @RequestParam("file") MultipartFile file,
      @RequestParam(PARAM_REVISION) long revision,
      @RequestHeader(HEADER_IDEMPOTENCY_KEY) String idempotencyKey,
      @RequestHeader(HEADER_REQUEST_ID) String requestId,
      @RequestHeader(value = HEADER_TRACEPARENT, required = false) String traceparent) {
    CallerContext.requireMutationHeaders(idempotencyKey, requestId);
    if (file == null || file.isEmpty()) {
      throw new org.springframework.web.server.ResponseStatusException(
          HttpStatus.BAD_REQUEST, "SKILL_CONTENT_REJECTED");
    }
    String markdown;
    try {
      markdown = new String(file.getBytes(), java.nio.charset.StandardCharsets.UTF_8);
    } catch (java.io.IOException exception) {
      throw new org.springframework.web.server.ResponseStatusException(
          HttpStatus.BAD_REQUEST, "SKILL_CONTENT_REJECTED", exception);
    }
    var actor = CallerContext.withCorrelation(requireMutationActor(courseId), requestId, traceparent);
    var result = drafts.uploadSkill(new CalibrationDraftService.DraftSkillUploadCommand(
        courseId, draftId, revision, draftSkillKey(draftId), "Draft skill", "", markdown, actor));
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(new SkillUploadResponse(result.skillVersionId(), result.revision()));
  }

  private static String draftSkillKey(UUID draftId) {
    String draft = draftId.toString().replace("-", "");
    String unique = UUID.randomUUID().toString().replace("-", "")
        .substring(0, DRAFT_KEY_SUFFIX_LENGTH);
    return "draft-" + draft + "-" + unique;
  }

  /** Starts one calibration run from a complete private draft.
   * @param courseId course scope
   * @param draftId private draft
   * @param idempotencyKey retry-safe mutation key
   * @param requestId request correlation
   * @param traceparent W3C trace context
   * @return queued run and location
   */
  @PostMapping("/{draftId}/runs")
  public ResponseEntity<ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration.CalibrationRunResponse>
      startRun(
          @PathVariable UUID courseId,
          @PathVariable UUID draftId,
          @RequestHeader(HEADER_IDEMPOTENCY_KEY) UUID idempotencyKey,
          @RequestHeader(HEADER_REQUEST_ID) String requestId,
          @RequestHeader(value = HEADER_TRACEPARENT, required = false) String traceparent) {
    var actor = CallerContext.withCorrelation(requireMutationActor(courseId), requestId, traceparent);
    var response = drafts.startRun(courseId, draftId, idempotencyKey, actor);
    var body = new ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration.CalibrationRunResponse(
        response.id(), response.courseId(), response.stage(), response.state(), response.progress(),
        response.rubricVersionId(), response.goldenSetVersionId(), response.modelDeploymentId(),
        response.maeFinal(), response.maxIndividualError(), response.reason(), response.createdAt(),
        response.finishedAt(), response.failureCode(), response.failureDetail(), response.expirationReason());
    return ResponseEntity.accepted()
        .location(URI.create("/api/llm/courses/" + courseId + "/calibration-runs/" + body.id()))
        .body(body);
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
      @JsonProperty("skill_version_ids") java.util.List<UUID> skillVersionIds) {
    private ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection toPort() {
      return new ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection(
          rubricVersionId, goldenSetVersionId, challengeId, skillVersionIds);
    }
  }

  /** Safe projection of the caller's own draft.
   * @param draftId draft id
   * @param courseId course id
   * @param challengeId optional challenge
   * @param targetType target type
   * @param revision optimistic revision
   * @param state lifecycle
   * @param baseline opaque draft baseline
   * @param createdAt creation instant
   * @param updatedAt update instant
   */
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
      @JsonProperty("skill_version_ids") java.util.List<UUID> skillVersionIds) {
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
    private static void requireMutationHeaders(String idempotencyKey, String requestId) {
      if (idempotencyKey == null || idempotencyKey.isBlank() || requestId == null || requestId.isBlank()) {
        throw new org.springframework.web.server.ResponseStatusException(
            HttpStatus.BAD_REQUEST, "DRAFT_REQUEST_INVALID");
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
