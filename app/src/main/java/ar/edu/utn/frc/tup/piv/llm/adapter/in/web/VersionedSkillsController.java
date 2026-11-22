package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GuardedBodyValidation;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill.CreateSkillRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill.CreateSkillVersionRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill.CloneSkillRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill.ContextBudgetEstimateResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill.SkillAttachmentReplaceRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill.SkillAttachmentRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill.SkillOrderRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill.PromoteSkillTagRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill.SkillReplacementRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill.SkillCatalogEntryResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill.SkillTagResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill.SkillTransitionRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill.SkillUsageResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill.SkillVersionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill.SkillVisibilityRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill.UpdateSkillMetadataRequest;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillUsageQueryUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.application.skill.CourseSkillAttachmentService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillCatalogQueryService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillCloneService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillContextBudgetService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillManagementService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillMarkdownImportParser;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillTagService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillVisibilityService;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillStateMachine;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.UsagePage;
import java.net.URI;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import jakarta.validation.Valid;

/**
 * Web adapter for additive, UUID-addressed skill operations.
 */
@RestController
@Validated
@RequestMapping("${app.api.private-path}")
public class VersionedSkillsController {

  /**
   * Authorization rule for these endpoints.
   */
  private static final String AUTHZ_PERMISSION_LLM_SKILL_READ = "llm.skill.read";
  /**
   * Authorization rule for these endpoints.
   */
  private static final String AUTHZ_PERMISSION_LLM_SKILL_WRITE = "llm.skill.write";
  /**
   * Visibility value readable by any teacher.
   */
  private static final String PUBLIC_VISIBILITY = "PUBLIC";
  /**
   * Stable error code for resource authorization failures.
   */
  private static final String SKILL_FORBIDDEN = "SKILL_FORBIDDEN";
  /**
   * Query parameter that establishes the optional course scope.
   */
  private static final String COURSE_COHORT_ID = "course_cohort_id";
  /**
   * Reader for the constrained front matter format accepted from imported
   * files.
   */
  private static final SkillMarkdownFileReader IMPORT_READER = new SkillMarkdownFileReader(
      new SkillMarkdownImportParser(Locale.ROOT));
  /**
   * Skill management input boundary.
   */
  private final SkillManagementUseCase management;
  /**
   * Usage query input boundary.
   */
  private final SkillUsageQueryUseCase usageQuery;
  /**
   * Gateway identity resolver.
   */
  private final GoldenSetAuthorization authorization;
  /**
   * Centralized course and ADMIN authorization policy.
   */
  private final CalibrationResourceAuthorization resourceAuthorization;
  /**
   * Catalog application service.
   */
  private final SkillCatalogQueryService catalogService;
  /**
   * Clone application service.
   */
  private final SkillCloneService cloneService;
  /**
   * Tag application service.
   */
  private final SkillTagService tagService;
  /**
   * Visibility application service.
   */
  private final SkillVisibilityService visibilityService;
  /**
   * Context budget application service.
   */
  private final SkillContextBudgetService budgetService;
  /**
   * Active skill set of a course.
   */
  private final CourseSkillAttachmentService courseAttachments;

  /** @param managementParam skill management boundary
   * @param usageParam skill usage query boundary
   * @param authorizationParam caller identity resolver
   * @param servicesParam grouped skills services
   * @param resourceAuthorizationParam course and ADMIN authorization policy */
  @org.springframework.beans.factory.annotation.Autowired
  public VersionedSkillsController(SkillManagementUseCase managementParam,
      SkillUsageQueryUseCase usageParam, GoldenSetAuthorization authorizationParam,
      SkillControllerServices servicesParam,
      CalibrationResourceAuthorization resourceAuthorizationParam) {
    this.management = Objects.requireNonNull(managementParam);
    this.usageQuery = Objects.requireNonNull(usageParam);
    this.authorization = Objects.requireNonNull(authorizationParam);
    this.resourceAuthorization = Objects.requireNonNull(resourceAuthorizationParam);
    this.catalogService = Objects.requireNonNull(Objects.requireNonNull(servicesParam).catalog());
    this.cloneService = Objects.requireNonNull(servicesParam.cloneService());
    this.tagService = Objects.requireNonNull(servicesParam.tags());
    this.visibilityService = Objects.requireNonNull(servicesParam.visibility());
    this.budgetService = Objects.requireNonNull(servicesParam.budget());
    this.courseAttachments = Objects.requireNonNull(servicesParam.courseAttachments());
  }

  /** Lists visible catalog entries from optional query filters.
   * @param filters optional catalog filters
   * @return visible catalog entries */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/evaluator-skill-catalog")
  public List<SkillCatalogEntryResponse> catalog(
      @RequestParam Map<String, String> filters) {
    UUID courseCohortId = optionalUuid(filters, COURSE_COHORT_ID);
    CallerIdentity caller = actor();
    authorizeCourseRead(courseCohortId, caller);
    var query = new SkillCatalogPort.CatalogQuery(courseCohortId,
        filters.get("text"), filters.get("tag"), filters.get("visibility"), filters.get("state"),
        optionalUuid(filters, "author_id"), courseCohortId == null ? "GLOBAL_PUBLIC" : "COURSE");
    var entries = courseCohortId == null && "true".equalsIgnoreCase(filters.get("include_own"))
        ? catalogService.searchWithOwn(query, caller.delegatedUserId())
        : catalogService.search(query);
    return entries.stream().map(SkillCatalogEntryResponse::from).toList();
  }

  /** Clones a public version; clones are private by construction.
   * @param skillVersionId source version
   * @param request clone request
   * @param requestId correlation identifier
   * @param traceparent W3C trace context
   * @return created private clone */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/evaluator-skill-versions/{skillVersionId}/clones")
  public ResponseEntity<SkillVersionResponse> clone(@PathVariable UUID skillVersionId,
      @Valid @RequestBody CloneSkillRequest request,
      @RequestHeader(value = "X-Request-Id", required = false) String requestId,
      @RequestHeader(value = "traceparent", required = false) String traceparent) {
    CallerIdentity caller = actor();
    var result = cloneService.clone(skillVersionId, request.targetSkillKey(), caller.delegatedUserId(),
        requestId, traceparent);
    return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(
        SkillManagementUseCase.Result.from(result, request.targetSkillKey(), null, null, null), false));
  }

  /** Reorders the catalog for an authorized course.
   * @param courseId course scope
   * @param request ordered version identifiers
   * @return empty response */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PutMapping("/courses/{courseId}/evaluator-skill-catalog/order")
  public ResponseEntity<Void> reorder(@PathVariable UUID courseId,
      @Valid @RequestBody SkillOrderRequest request) {
    CallerIdentity caller = actor();
    authorizeCourseMutation(courseId, caller);
    catalogService.reorder(courseId, request.skillVersionIds(), caller.delegatedUserId());
    return ResponseEntity.noContent().build();
  }

  /** Lists catalog tags without exposing private content.
   * @param scope requested visibility scope
   * @param courseCohortId optional course scope
   * @return visible tags */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/evaluator-skill-tags")
  public List<SkillTagResponse> tags(
      @RequestParam(name = "scope", defaultValue = "GLOBAL_PUBLIC") String scope,
      @RequestParam(name = COURSE_COHORT_ID, required = false) UUID courseCohortId) {
    CallerIdentity caller = actor();
    authorizeCourseRead(courseCohortId, caller);
    return tagService.list(scope, courseCohortId).stream().map(SkillTagResponse::from).toList();
  }

  /**
   * Promotes a tag to the central catalogue; the permission code carries the
   * ADMIN rule.
   * @param request promotion request
   * @return promoted central tag
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "llm.skill-admin.write", legacyRoles = {ADMIN_ROLE})
  @PostMapping("/evaluator-skill-tags/promote")
  public SkillTagResponse promoteTag(@Valid @RequestBody PromoteSkillTagRequest request) {
    CallerIdentity caller = actor();
    return SkillTagResponse.from(tagService.promote(request.name(), request.displayName(),
        caller.delegatedUserId()));
  }

  /**
   * Changes visibility while retaining immutable versions and historical uses.
   * @param skillKey compatibility key
   * @param request visibility request
   * @return updated skill projection
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PatchMapping("/evaluator-skills/{skillKey}/visibility")
  public SkillVersionResponse visibility(@PathVariable String skillKey,
      @Valid @RequestBody SkillVisibilityRequest request) {
    CallerIdentity caller = actor();
    authorizeVisibility(skillKey, caller);
    authorizeCourseMutationForSkill(skillKey, caller);
    authorizeProtectedSkillMutation(skillKey, caller);
    var metadata = visibilityService.change(new SkillVisibilityService.VisibilityChange(skillKey,
        request.name(), request.description(), request.visibility(), caller));
    var version = management.versions(skillKey).stream().findFirst()
        .orElseThrow(() -> new SkillManagementService.SkillNotFoundException("SKILL_NOT_FOUND"));
    return new SkillVersionResponse(version.skillVersionId(), version.artifactId(), skillKey,
        metadata.name(), metadata.description(), version.version(), version.state().name(),
        version.contentHash(), null, null);
  }

  /** Estimates context locally; admission remains the gateway's responsibility.
   * @param model model identifier
   * @param components context components
   * @return deterministic context estimate */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/evaluator-skill-context/estimate")
  public ContextBudgetEstimateResponse estimate(@RequestParam String model,
      @RequestBody Map<String, String> components) {
    actor();
    return ContextBudgetEstimateResponse.from(budgetService.estimate(model, components));
  }

  /** Creates a sanitized skill version.
   * @param request validated creation request
   * @return created version
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/evaluator-skills")
  @org.springframework.transaction.annotation.Transactional
  public ResponseEntity<SkillVersionResponse> create(@Valid @RequestBody CreateSkillRequest request) {
    CallerIdentity actor = actor();
    authorizeCourseMutation(request.courseCohortId(), actor);
    var result = management.create(new SkillManagementUseCase.CreateCommand(
        request.skillKey(), request.name(), request.description(), request.visibility(),
        request.contentMarkdown(), actor.delegatedUserId(), request.courseCohortId()));
    Set<UUID> courseIds = new LinkedHashSet<>();
    if (request.courseIds() != null) {
      courseIds.addAll(request.courseIds());
    }
    if (request.courseCohortId() != null) {
      courseIds.add(request.courseCohortId());
    }
    int order = 0;
    for (UUID courseId : courseIds) {
      authorizeCourseMutation(courseId, actor);
      catalogService.associate(result.skillVersionId(), courseId, order++, actor.delegatedUserId());
    }
    if (request.tags() != null) {
      for (String tag : request.tags()) {
        if (tag != null && !tag.isBlank()) {
          var customTag = tagService.createCustom(tag, tag.trim(), actor.delegatedUserId());
          catalogService.attachTag(result.skillVersionId(), customTag.name(), actor.delegatedUserId());
        }
      }
    }
    return ResponseEntity.created(URI.create("/api/llm/evaluator-skill-versions/"
        + result.skillVersionId())).body(toResponse(result, false));
  }

  /**
   * Imports a reusable skill from a Markdown file with constrained front
   * matter. With {@code course_cohort_id} it is also attached to that
   * course; without it the skill stays in the catalog. Atomic on 422.
   * @param file uploaded Markdown file
   * @param courseId optional course scope that receives the attachment
   * @return imported immutable first version
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping(value = "/evaluator-skills/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @org.springframework.transaction.annotation.Transactional
  public ResponseEntity<SkillVersionResponse> importSkill(
      @RequestParam("file") MultipartFile file,
      @RequestParam(value = COURSE_COHORT_ID, required = false) UUID courseId) {
    CallerIdentity actor = actor();
    authorizeImportScope(courseId, actor);
    var imported = IMPORT_READER.parse(file);
    var result = management.create(new SkillManagementUseCase.CreateCommand(
        imported.skillKey(), imported.name(), imported.description(), imported.visibility(),
        imported.markdown(), actor.delegatedUserId(), courseId));
    if (courseId != null) {
      management.attach(new SkillManagementUseCase.AttachmentCommand(courseId, null,
          List.of(result.skillVersionId()), actor.delegatedUserId()));
    }
    return ResponseEntity.created(URI.create("/api/llm/evaluator-skill-versions/"
        + result.skillVersionId())).body(toResponse(result, false));
  }

  /** Imports an explicit new immutable version for an existing skill family.
   * @param skillKey existing skill family identifier
   * @param file uploaded Markdown file
   * @param courseId optional course scope
   * @return imported immutable version
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping(value = "/evaluator-skills/{skillKey}/versions/import",
      consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public ResponseEntity<SkillVersionResponse> importVersion(
      @PathVariable String skillKey,
      @RequestParam("file") MultipartFile file,
      @RequestParam(value = COURSE_COHORT_ID, required = false) UUID courseId) {
    CallerIdentity actor = actor();
    authorizeImportScope(courseId, actor);
    authorizeImportedVersion(skillKey, actor);
    var imported = IMPORT_READER.parse(file);
    if (!skillKey.equals(imported.skillKey())) {
      throw new SkillManagementService.SkillRequestInvalidException("SKILL_IMPORT_KEY_MISMATCH");
    }
    var result = management.createVersion(new SkillManagementUseCase.CreateVersionCommand(
        skillKey, imported.markdown(), null, actor.delegatedUserId(), courseId));
    return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(result, false));
  }

  /** Lists versions visible to the caller for a family.
   * @param skillKey compatibility key
   * @return versions in ascending order
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/evaluator-skills/{skillKey}/versions")
  public List<SkillVersionResponse> versions(@PathVariable String skillKey) {
    CallerIdentity caller = actor();
    authorizeRead(skillKey, caller);
    return management.versions(skillKey).stream()
        .map(result -> toResponse(result, false)).toList();
  }

  /** Creates a new sanitized version without changing prior snapshots.
   * @param skillKey compatibility key
   * @param request validated version request
   * @return created version
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/evaluator-skills/{skillKey}/versions")
  public ResponseEntity<SkillVersionResponse> createVersion(@PathVariable String skillKey,
      @Valid @RequestBody CreateSkillVersionRequest request) {
    CallerIdentity actor = actor();
    authorizeVisibility(skillKey, actor);
    authorizeCourseMutationForSkill(skillKey, actor);
    authorizeProtectedSkillMutation(skillKey, actor);
    authorizeCourseMutation(request.courseCohortId(), actor);
    var result = management.createVersion(new SkillManagementUseCase.CreateVersionCommand(
        skillKey, request.contentMarkdown(), request.versionNumber(), actor.delegatedUserId(),
        request.courseCohortId()));
    return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(result, false));
  }

  /** Updates metadata only; content hash and version remain unchanged.
   * @param skillKey compatibility key
   * @param ifMatch optimistic version
   * @param request metadata request
   * @return updated projection
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PatchMapping("/evaluator-skills/{skillKey}")
  public SkillVersionResponse updateMetadata(@PathVariable String skillKey,
      @RequestHeader(value = "If-Match", required = false) String ifMatch,
      @Valid @RequestBody UpdateSkillMetadataRequest request) {
    CallerIdentity actor = actor();
    authorizeVisibility(skillKey, actor);
    authorizeCourseMutationForSkill(skillKey, actor);
    authorizeProtectedSkillMutation(skillKey, actor);
    var result = management.updateMetadata(new SkillManagementUseCase.UpdateMetadataCommand(
        skillKey, request.name(), request.description(), request.visibility(),
        actor.delegatedUserId(), ifMatch));
    return toResponse(result, false);
  }

  /** Returns content only through an explicit, authenticated read.
   * @param skillVersionId exact version
   * @return version with content
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/evaluator-skill-versions/{skillVersionId}/content")
  public SkillVersionResponse content(@PathVariable UUID skillVersionId) {
    CallerIdentity caller = actor();
    String skillKey = visibilityService.skillKey(skillVersionId);
    if (skillKey == null) {
      throw new SkillManagementService.SkillForbiddenException(SKILL_FORBIDDEN);
    }
    authorizeRead(skillKey, caller);
    return toResponse(management.content(skillVersionId), true);
  }

  /** Pins a version for the current caller.
   * @param skillVersionId exact version
   * @return empty response
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/evaluator-skill-versions/{skillVersionId}/favorite")
  public ResponseEntity<Void> favorite(@PathVariable UUID skillVersionId) {
    CallerIdentity caller = actor();
    authorizeFavorite(skillVersionId, caller);
    management.favorite(new SkillManagementUseCase.FavoriteCommand(
        caller.delegatedUserId(), skillVersionId, caller.requestId(), caller.traceparent()));
    return ResponseEntity.noContent().build();
  }

  /** Removes a version favorite.
   * @param skillVersionId exact version
   * @return empty response
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @DeleteMapping("/evaluator-skill-versions/{skillVersionId}/favorite")
  public ResponseEntity<Void> unfavorite(@PathVariable UUID skillVersionId) {
    CallerIdentity caller = actor();
    authorizeFavorite(skillVersionId, caller);
    management.unfavorite(new SkillManagementUseCase.FavoriteCommand(
        caller.delegatedUserId(), skillVersionId));
    return ResponseEntity.noContent().build();
  }

  /** Performs an explicit favorite migration.
   * @param skillKey compatibility key
   * @param fromSkillVersionId source version
   * @param toSkillVersionId target version
   * @return empty response
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/evaluator-skills/{skillKey}/favorites/migrate")
  public ResponseEntity<Void> migrateFavorite(@PathVariable String skillKey,
      @RequestParam(name = "from_skill_version_id") UUID fromSkillVersionId,
      @RequestParam(name = "to_skill_version_id") UUID toSkillVersionId) {
    CallerIdentity caller = actor();
    authorizeFavoriteFamily(skillKey, caller);
    management.migrateFavorite(new SkillManagementUseCase.FavoriteMigrationCommand(
        skillKey, caller.delegatedUserId(), fromSkillVersionId, toSkillVersionId));
    return ResponseEntity.noContent().build();
  }

  /** Applies a state-machine transition to one immutable version.
   * @param skillVersionId exact version
   * @param requestId request correlation identifier
   * @param traceparent W3C trace context
   * @param request transition request
   * @return transitioned version
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/evaluator-skill-versions/{skillVersionId}/transitions")
  public SkillVersionResponse transition(@PathVariable UUID skillVersionId,
      @RequestHeader(value = "X-Request-Id", required = false) String requestId,
      @RequestHeader(value = "traceparent", required = false) String traceparent,
      @Valid @RequestBody SkillTransitionRequest request) {
    CallerIdentity actor = actor();
    authorizePrivateVersion(skillVersionId, actor);
    authorizeCourseMutationForVersion(skillVersionId, actor);
    SkillState target;
    try {
      target = SkillState.valueOf(request.target().trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException exception) {
      throw new SkillManagementService.SkillRequestInvalidException(
          "Estado de skill inválido", exception);
    }
    visibilityService.version(skillVersionId).ifPresent(current -> {
      if (target == SkillState.AVAILABLE && (current.version().state() == SkillState.SUSPENDED
          || current.version().state() == SkillState.UNDER_REVIEW)) {
        requireAdmin(actor);
      }
    });
    return toResponse(management.transition(new SkillManagementUseCase.TransitionCommand(
        skillVersionId, target, request.reason(), actor.delegatedUserId(), requestId,
        traceparent)), false);
  }

  /** Attaches exact versions to a course/challenge in request order.
   * @param courseId course/cohort partition
   * @param request attachment request
   * @return attached versions
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/courses/{courseId}/evaluator-skill-attachments")
  public List<SkillVersionResponse> attach(@PathVariable UUID courseId,
      @Valid @RequestBody SkillAttachmentRequest request) {
    CallerIdentity actor = actor();
    authorizeCourseMutation(courseId, actor);
    request.skillVersionIds().forEach(versionId -> authorizeAttachment(versionId, courseId, actor));
    return management.attach(new SkillManagementUseCase.AttachmentCommand(
        courseId, request.challengeId(), request.skillVersionIds(), actor.delegatedUserId()))
        .stream().map(result -> toResponse(result, false)).toList();
  }

  /** Lists the active course-level versions in execution order, without content.
   * @param courseId course/cohort partition
   * @return active versions
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/courses/{courseId}/evaluator-skill-attachments")
  public List<SkillVersionResponse> attachments(@PathVariable UUID courseId) {
    authorizeCourseRead(courseId, actor());
    return courseAttachments.active(courseId).stream()
        .map(result -> toResponse(result, false)).toList();
  }

  /** Replaces the active course-level set; the header warns about recalibration.
   * @param courseId course/cohort partition
   * @param request versions that stay active, in order; may be empty
   * @return the resulting active versions
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PutMapping("/courses/{courseId}/evaluator-skill-attachments")
  public ResponseEntity<List<SkillVersionResponse>> replaceAttachments(
      @PathVariable UUID courseId, @RequestBody SkillAttachmentReplaceRequest request)
      throws MethodArgumentNotValidException {
    // La guarda va antes que la validación del cuerpo: un servicio no recibe un 400.
    CallerIdentity actor = actor();
    GuardedBodyValidation.validate(request);
    authorizeCourseMutation(courseId, actor);
    request.skillVersionIds().forEach(versionId -> {
      management.content(versionId);
      authorizeAttachment(versionId, courseId, actor);
    });
    var replaced = courseAttachments.replace(courseId, request.skillVersionIds());
    var builder = ResponseEntity.ok();
    if (replaced.recalibrationRequired()) {
      builder.header(EvaluatorSkillsController.RECALIBRATION_HEADER, "true");
    }
    return builder.body(replaced.skills().stream().map(result -> toResponse(result, false)).toList());
  }

  /** @param courseId course/cohort partition
   * @param challengeId optional challenge
   * @param skillVersionId optional exact version
   * @param includeHistorical include legacy history
   * @param page window bound from the optional limit and offset query params
   * @return safe usage projections
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/courses/{courseId}/evaluator-skill-usage")
  public List<SkillUsageResponse> usage(@PathVariable UUID courseId,
      @RequestParam(name = "challenge_id", required = false) UUID challengeId,
      @RequestParam(name = "skill_version_id", required = false) UUID skillVersionId,
      @RequestParam(name = "include_historical", defaultValue = "false") boolean includeHistorical,
      UsagePage page) {
    CallerIdentity actor = actor();
    authorizeCourseRead(courseId, actor);
    return usageQuery.find(new SkillUsageQueryUseCase.UsageQuery(
            courseId, challengeId, skillVersionId, includeHistorical, actor.delegatedUserId(),
            page))
        .stream().map(view -> new SkillUsageResponse(view.skillVersionId(), view.courseId(),
            view.challengeId(), view.calibrationRunId(), view.attemptId(), view.usageKind(),
            view.snapshotHash(), view.usedAt())).toList();
  }

  /** Explicit replacement request; no worker path calls this endpoint.
   * @param skillVersionId old version path identifier
   * @param request replacement request
   * @return replacement projection
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE,
          PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/evaluator-skill-versions/{skillVersionId}/replacements")
  public ResponseEntity<SkillVersionResponse> replace(@PathVariable UUID skillVersionId,
      @Valid @RequestBody SkillReplacementRequest request) {
    CallerIdentity caller = actor();
    if (!request.oldSkillVersionId().equals(skillVersionId)) {
      throw new SkillManagementService.SkillRequestInvalidException(
          "La versión de reemplazo no coincide con la ruta");
    }
    authorizePrivateVersion(skillVersionId, caller);
    authorizeCourseMutationForVersion(skillVersionId, caller);
    authorizePrivateVersion(request.replacementSkillVersionId(), caller);
    authorizeCourseMutationForVersion(request.replacementSkillVersionId(), caller);
    var replacement = management.replace(new SkillManagementUseCase.ReplacementCommand(
        request.failedRunId(), request.oldSkillVersionId(), request.replacementSkillVersionId(),
        caller.delegatedUserId()));
    return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(replacement, false));
  }

  private CallerIdentity actor() {
    return authorization.requirePermittedUser();
  }

  private static UUID optionalUuid(Map<String, String> filters, String name) {
    String value = filters.get(name);
    if (value == null || value.isBlank()) {
      return null;
    }
    try {
      return UUID.fromString(value);
    } catch (IllegalArgumentException exception) {
      throw new SkillManagementService.SkillRequestInvalidException(
          "Parámetro UUID inválido: " + name, exception);
    }
  }

  private static boolean isServerError(CodedException exception) {
    return LlmErrorCode.statusOf(exception).is5xxServerError();
  }

  private void authorizeCourseMutation(UUID courseId, CallerIdentity actor) {
    if (courseId == null) {
      return;
    }
    try {
      resourceAuthorization.requireCourseMutation(courseId, actor);
    } catch (CodedException exception) {
      if (isServerError(exception)) {
        throw new SkillManagementService.SkillDependencyException(
          "Courses no está disponible", exception);
      }
      throw new SkillManagementService.SkillForbiddenException(SKILL_FORBIDDEN, exception);
    }
  }

  private void authorizeCourseRead(UUID courseId, CallerIdentity actor) {
    if (courseId == null) {
      return;
    }
    try {
      resourceAuthorization.requireCourseTeacher(courseId, actor);
    } catch (CodedException exception) {
      if (isServerError(exception)) {
        throw new SkillManagementService.SkillDependencyException(
            "Courses no está disponible", exception);
      }
      throw new SkillManagementService.SkillForbiddenException(SKILL_FORBIDDEN, exception);
    }
  }

  private void authorizeImportScope(UUID courseId, CallerIdentity actor) {
    if (courseId == null) {
      requireAdmin(actor);
      return;
    }
    try {
      authorizeCourseMutation(courseId, actor);
    } catch (SkillManagementService.SkillForbiddenException exception) {
      requireAdmin(actor);
    }
  }

  private void authorizeImportedVersion(String skillKey, CallerIdentity actor) {
    try {
      authorizeVisibility(skillKey, actor);
    } catch (SkillManagementService.SkillForbiddenException exception) {
      requireAdmin(actor);
    }
  }

  private void requireAdmin(CallerIdentity actor) {
    resourceAuthorization.requireSkillAdministration(actor);
  }

  /** Lectura: una skill PUBLIC y usable la ve cualquier docente.
   * @param skillKey clave de la skill a leer
   * @param caller identidad del llamador */
  private void authorizeRead(String skillKey, CallerIdentity caller) {
    java.util.Optional<SkillVersionPort.SkillVersionWithMetadata> latestResult =
        visibilityService.latest(skillKey);
    SkillVersionPort.SkillVersionWithMetadata latest = latestResult == null
        ? null : latestResult.orElse(null);
    if (latest != null && PUBLIC_VISIBILITY.equalsIgnoreCase(latest.visibility())
        && SkillStateMachine.canUse(latest.version().state())) {
      return;
    }
    authorizeVisibility(skillKey, caller);
  }

  private void authorizeVisibility(String skillKey, CallerIdentity caller) {
    UUID owner = visibilityService.owner(skillKey);
    if (owner == null) {
      throw new SkillManagementService.SkillForbiddenException(SKILL_FORBIDDEN);
    }
    if (owner.equals(caller.delegatedUserId())) {
      return;
    }
    boolean authorizedTeacher = visibilityService.courseIds(skillKey).stream().anyMatch(courseId -> {
      try {
        resourceAuthorization.requireCourseTeacher(courseId, caller);
        return true;
      } catch (CodedException exception) {
        if (isServerError(exception)) {
          throw new SkillManagementService.SkillDependencyException(
              "Courses no está disponible", exception);
        }
        return false;
      }
    });
    if (!authorizedTeacher) {
      throw new SkillManagementService.SkillForbiddenException(SKILL_FORBIDDEN);
    }
  }

  private void authorizeCourseMutationForVersion(UUID skillVersionId, CallerIdentity actor) {
    authorizeCourseMutationForSkill(visibilityService.skillKey(skillVersionId), actor);
  }

  private void authorizeCourseMutationForSkill(String skillKey, CallerIdentity actor) {
    for (UUID courseId : visibilityService.courseIds(skillKey)) {
      authorizeCourseMutation(courseId, actor);
    }
  }

  private void authorizeProtectedSkillMutation(String skillKey, CallerIdentity actor) {
    visibilityService.latest(skillKey).ifPresent(latest -> {
      SkillState state = latest.version().state();
      if (state == SkillState.SUSPENDED || state == SkillState.UNDER_REVIEW) {
        requireAdmin(actor);
      }
    });
  }

  private void authorizePrivateVersion(UUID skillVersionId, CallerIdentity caller) {
    String skillKey = visibilityService.skillKey(skillVersionId);
    if (skillKey == null) {
      throw new SkillManagementService.SkillForbiddenException(SKILL_FORBIDDEN);
    }
    authorizeVisibility(skillKey, caller);
  }

  private void authorizeFavorite(UUID skillVersionId, CallerIdentity caller) {
    SkillVersionPort.SkillVersionWithMetadata version = versionMetadata(skillVersionId);
    if (version != null && PUBLIC_VISIBILITY.equalsIgnoreCase(version.visibility())
        && SkillStateMachine.canUse(version.version().state())) {
      return;
    }
    authorizePrivateVersion(skillVersionId, caller);
  }

  private void authorizeFavoriteFamily(String skillKey, CallerIdentity caller) {
    java.util.Optional<SkillVersionPort.SkillVersionWithMetadata> latestResult =
        visibilityService.latest(skillKey);
    SkillVersionPort.SkillVersionWithMetadata latest = latestResult == null
        ? null : latestResult.orElse(null);
    if (latest != null && PUBLIC_VISIBILITY.equalsIgnoreCase(latest.visibility())
        && SkillStateMachine.canUse(latest.version().state())) {
      return;
    }
    authorizeVisibility(skillKey, caller);
  }

  private void authorizeAttachment(UUID skillVersionId, UUID courseId, CallerIdentity caller) {
    SkillVersionPort.SkillVersionWithMetadata version = versionMetadata(skillVersionId);
    String skillKey = visibilityService.skillKey(skillVersionId);
    if (version == null || skillKey == null) {
      throw new SkillManagementService.SkillForbiddenException(SKILL_FORBIDDEN);
    }
    if (PUBLIC_VISIBILITY.equalsIgnoreCase(version.visibility())
        || version.authorId() != null && version.authorId().equals(caller.delegatedUserId())
        || visibilityService.courseIds(skillKey).contains(courseId)) {
      return;
    }
    throw new SkillManagementService.SkillForbiddenException(SKILL_FORBIDDEN);
  }

  private SkillVersionPort.SkillVersionWithMetadata versionMetadata(UUID skillVersionId) {
    java.util.Optional<SkillVersionPort.SkillVersionWithMetadata> metadata =
        visibilityService.version(skillVersionId);
    return metadata == null ? null : metadata.orElse(null);
  }

  private static SkillVersionResponse toResponse(SkillManagementUseCase.Result result,
      boolean includeContent) {
    return new SkillVersionResponse(result.skillVersionId(), result.artifactId(), result.skillKey(),
        result.name(), result.description(), result.version(), result.state().name(),
        result.contentHash(), includeContent ? result.contentMarkdown() : null,
        result.recalibrationRequired() ? Boolean.TRUE : null);
  }
}
