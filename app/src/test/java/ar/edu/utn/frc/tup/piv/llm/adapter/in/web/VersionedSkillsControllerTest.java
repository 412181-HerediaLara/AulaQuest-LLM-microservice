package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillUsageQueryUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillManagementService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.CourseSkillAttachmentService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillCatalogQueryService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillTagService;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillCatalogTag;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillVisibilityService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillCloneService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillContextBudgetService;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillContentRejected;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillStateMachine;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class VersionedSkillsControllerTest {
  private final SkillManagementUseCase management = mock(SkillManagementUseCase.class);
  private final SkillUsageQueryUseCase usage = mock(SkillUsageQueryUseCase.class);
  private final GoldenSetAuthorization authorization = mock(GoldenSetAuthorization.class);
  private final CalibrationResourceAuthorization resourceAuthorization =
      mock(CalibrationResourceAuthorization.class);
  private final SkillVisibilityService visibility = mock(SkillVisibilityService.class);
  private final SkillCatalogQueryService catalog = mock(SkillCatalogQueryService.class);
  private final SkillTagService tags = mock(SkillTagService.class);
  private final SkillCloneService clones = mock(SkillCloneService.class);
  private final SkillContextBudgetService budget = mock(SkillContextBudgetService.class);
  private final CourseSkillAttachmentService attachments = mock(CourseSkillAttachmentService.class);
  private final CallerIdentity actor = new CallerIdentity(
      "admin-service", UUID.randomUUID(), "req-1", "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01");
  private MockMvc mvc;
  /** Front matter con &, [, { y * en los valores, válido para la importación. */
  private static final String IMPORT_FRONT_MATTER = "---\nskill_key: importada\nname: Importada & [x] {y} *z*\n"
      + "visibility: PRIVATE\n---\n# Instrucciones\n- Mirá los nombres.\n";


  @BeforeEach
  void setUp() {
    when(authorization.requirePermittedUser()).thenReturn(actor);
    mvc = MockMvcBuilders.standaloneSetup(
            new VersionedSkillsController(management, usage, authorization,
                new SkillControllerServices(catalog, clones, tags, visibility, budget, attachments),
                resourceAuthorization))
        .setControllerAdvice(new SkillProblemHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .build();
  }

  @Test
  void createsVersionAndReturnsRequestCorrelation() throws Exception {
    when(management.create(any())).thenReturn(result(SkillState.AVAILABLE));

    mvc.perform(post("/api/llm/evaluator-skills")
            .header("X-Request-Id", "req-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"skill_key\":\"review\",\"name\":\"Review\","
                + "\"content_markdown\":\"# Safe\"}"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.skill_key").value("review"));
  }

  @Test
  void createAssociatesCoursesAndCustomTagsWithCreatedVersion() throws Exception {
    UUID courseId = UUID.randomUUID();
    when(management.create(any())).thenReturn(result(SkillState.AVAILABLE));
    SkillCatalogTag tag = new SkillCatalogTag(UUID.randomUUID(), "assessment", "Assessment",
        SkillCatalogTag.TagType.CUSTOM);
    when(tags.createCustom("assessment", "assessment", actor.delegatedUserId())).thenReturn(tag);

    mvc.perform(post("/api/llm/evaluator-skills")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"Review\",\"content_markdown\":\"# Safe\","
                + "\"course_ids\":[\"" + courseId + "\"],\"tags\":[\"assessment\"]}"))
        .andExpect(status().isCreated());

    verify(catalog).associate(any(UUID.class), org.mockito.ArgumentMatchers.eq(courseId),
        org.mockito.ArgumentMatchers.eq(0), org.mockito.ArgumentMatchers.eq(actor.delegatedUserId()));
    verify(catalog).attachTag(any(UUID.class), org.mockito.ArgumentMatchers.eq("assessment"),
        org.mockito.ArgumentMatchers.eq(actor.delegatedUserId()));
  }

  @Test
  void mapsSanitizationTo400WithoutEchoingContent() throws Exception {
    when(management.create(any())).thenThrow(
        new SkillContentRejected(SkillMarkdownSanitizer.REJECTED, "HTML_INLINE"));

    mvc.perform(post("/api/llm/evaluator-skills")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"Review\",\"content_markdown\":\"<script>secret</script>\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("SKILL_CONTENT_REJECTED"))
        .andExpect(jsonPath("$.detail").value("SKILL_CONTENT_REJECTED"));
  }

  @Test
  void mapsSizeLimitTo413() throws Exception {
    when(management.create(any())).thenThrow(
        new SkillContentRejected(SkillMarkdownSanitizer.TOO_LARGE, "SIZE_LIMIT"));

    mvc.perform(post("/api/llm/evaluator-skills")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"Review\",\"content_markdown\":\"large\"}"))
        .andExpect(status().isPayloadTooLarge())
        .andExpect(jsonPath("$.code").value("SKILL_CONTENT_TOO_LARGE"));
  }

  @Test
  void importsMarkdownSkillForAnAuthorizedCourse() throws Exception {
    UUID courseId = UUID.randomUUID();
    when(management.create(any())).thenReturn(result(SkillState.AVAILABLE));
    MockMultipartFile file = new MockMultipartFile("file", "SKILL.md", "text/markdown",
        "---\nskill_key: review\nname: Review\nvisibility: PRIVATE\n---\n# Safe".getBytes());

    mvc.perform(multipart("/api/llm/evaluator-skills/import").file(file)
            .param("course_cohort_id", courseId.toString()))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.skill_key").value("review"));
  }

  @Test
  void rejectsImportedFileWithInvalidMetadata() throws Exception {
    UUID courseId = UUID.randomUUID();
    MockMultipartFile file = new MockMultipartFile("file", "SKILL.md", "text/markdown",
        "# Missing front matter".getBytes());

    mvc.perform(multipart("/api/llm/evaluator-skills/import").file(file)
            .param("course_cohort_id", courseId.toString()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("SKILL_REQUEST_INVALID"));
  }

  @Test
  void mapsNotFoundAndInvalidTransition() throws Exception {
    UUID favoriteVersion = UUID.randomUUID();
    when(visibility.skillKey(favoriteVersion)).thenReturn("review");
    when(visibility.owner("review")).thenReturn(actor.delegatedUserId());
    doThrow(new SkillManagementService.SkillNotFoundException("SKILL_VERSION_NOT_FOUND"))
        .when(management).favorite(any());
    mvc.perform(post("/api/llm/evaluator-skill-versions/{id}/favorite", favoriteVersion))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("SKILL_VERSION_NOT_FOUND"));

    UUID transitionVersion = UUID.randomUUID();
    when(visibility.skillKey(transitionVersion)).thenReturn("review");
    when(visibility.owner("review")).thenReturn(actor.delegatedUserId());
    when(management.transition(any())).thenThrow(
        new SkillStateMachine.SkillInvalidTransition(SkillState.ARCHIVED, SkillState.AVAILABLE));
    mvc.perform(post("/api/llm/evaluator-skill-versions/{id}/transitions", transitionVersion)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"target\":\"AVAILABLE\",\"reason\":\"reopen\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("SKILL_INVALID_TRANSITION"));
  }

  @Test
  void mapsCourseAuthorizationAndCourseTimeout() throws Exception {
    UUID courseId = UUID.randomUUID();
    when(management.create(any())).thenReturn(result(SkillState.AVAILABLE));
    doThrow(LlmErrorCode.FORBIDDEN.exception("forbidden"))
        .when(resourceAuthorization).requireCourseMutation(any(), any());
    String body = "{\"name\":\"Review\",\"course_cohort_id\":\"" + courseId
        + "\",\"content_markdown\":\"# Safe\"}";
    mvc.perform(post("/api/llm/evaluator-skills")
            .contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SKILL_FORBIDDEN"));

    doThrow(LlmErrorCode.SERVICE_UNAVAILABLE.exception("service unavailable"))
        .when(resourceAuthorization).requireCourseMutation(any(), any());
    mvc.perform(post("/api/llm/evaluator-skills")
            .contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("SKILL_DEPENDENCY_FAILURE"));
  }

  @Test
  void visibilityAllowsOwnerAndRejectsUnauthorizedThirdParty() throws Exception {
    UUID skillOwner = actor.delegatedUserId();
    when(visibility.owner("review")).thenReturn(skillOwner);
    when(visibility.change(any(SkillVisibilityService.VisibilityChange.class))).thenReturn(
        new SkillVersionPort.SkillMetadata("Review", "", "PRIVATE"));
    when(management.versions("review")).thenReturn(java.util.List.of(result(SkillState.AVAILABLE)));
    mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
            "/api/llm/evaluator-skills/review/visibility")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"Review\",\"description\":\"\",\"visibility\":\"PRIVATE\"}"))
        .andExpect(status().isOk());

    UUID thirdParty = UUID.randomUUID();
    when(authorization.requirePermittedUser()).thenReturn(new CallerIdentity("gateway", thirdParty,
        "req-2", actor.traceparent()));
    when(visibility.owner("review")).thenReturn(skillOwner);
    when(visibility.courseIds("review")).thenReturn(java.util.List.of());
    mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
            "/api/llm/evaluator-skills/review/visibility")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"Review\",\"description\":\"\",\"visibility\":\"PUBLIC\"}"))
        .andExpect(status().isForbidden());
  }

  @Test
  void privateVersionsAreNotReadableByUnauthorizedThirdParty() throws Exception {
    UUID owner = UUID.randomUUID();
    UUID thirdParty = UUID.randomUUID();
    when(authorization.requirePermittedUser()).thenReturn(new CallerIdentity("gateway", thirdParty,
        "req-private-read", actor.traceparent()));
    when(management.versions("private-review")).thenReturn(
        java.util.List.of(result(SkillState.AVAILABLE)));
    when(visibility.owner("private-review")).thenReturn(owner);
    when(visibility.courseIds("private-review")).thenReturn(java.util.List.of());

    mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
            "/api/llm/evaluator-skills/private-review/versions"))
        .andExpect(status().isForbidden());
  }

  @Test
  void publicSystemSkillWithoutAuthorIsReadableByAnyTeacher() throws Exception {
    UUID versionId = UUID.randomUUID();
    SkillVersion version = new SkillVersion(versionId, UUID.randomUUID(), 1, "# Safe",
        "a".repeat(64), SkillState.AVAILABLE, UUID.randomUUID(), Instant.now(), Instant.now(), null);
    var published = new SkillVersionPort.SkillVersionWithMetadata(
        version, "Review", "", "PUBLIC", null);
    when(visibility.latest("code_quality")).thenReturn(java.util.Optional.of(published));
    when(visibility.skillKey(versionId)).thenReturn("code_quality");
    when(management.versions("code_quality")).thenReturn(
        java.util.List.of(result(SkillState.AVAILABLE)));
    when(management.content(versionId)).thenReturn(result(SkillState.AVAILABLE));

    mvc.perform(get("/api/llm/evaluator-skills/code_quality/versions"))
        .andExpect(status().isOk());
    mvc.perform(get("/api/llm/evaluator-skill-versions/{id}/content", versionId))
        .andExpect(status().isOk());
  }

  @Test
  void privateContentIsNotReadableByUnauthorizedThirdParty() throws Exception {
    UUID owner = UUID.randomUUID();
    UUID thirdParty = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();
    when(authorization.requirePermittedUser()).thenReturn(new CallerIdentity("gateway", thirdParty,
        "req-private-content", actor.traceparent()));
    when(visibility.skillKey(versionId)).thenReturn("private-review");
    when(visibility.owner("private-review")).thenReturn(owner);
    when(visibility.courseIds("private-review")).thenReturn(java.util.List.of());

    mvc.perform(get("/api/llm/evaluator-skill-versions/{id}/content", versionId))
        .andExpect(status().isForbidden());
  }

  @Test
  void privateVersionsAreReadableByOwnerAndAuthorizedTeacher() throws Exception {
    UUID versionId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    when(visibility.skillKey(versionId)).thenReturn("private-review");
    when(management.content(versionId)).thenReturn(result(SkillState.AVAILABLE));
    when(visibility.owner("private-review")).thenReturn(actor.delegatedUserId());

    mvc.perform(get("/api/llm/evaluator-skill-versions/{id}/content", versionId))
        .andExpect(status().isOk());

    UUID teacher = UUID.randomUUID();
    when(authorization.requirePermittedUser()).thenReturn(new CallerIdentity("gateway", teacher,
        "req-teacher", actor.traceparent()));
    when(visibility.owner("private-review")).thenReturn(UUID.randomUUID());
    when(visibility.courseIds("private-review")).thenReturn(java.util.List.of(courseId));

    mvc.perform(get("/api/llm/evaluator-skills/private-review/versions"))
        .andExpect(status().isOk());
    mvc.perform(get("/api/llm/evaluator-skill-versions/{id}/content", versionId))
        .andExpect(status().isOk());
  }

  @Test
  void privateReadReturnsDependencyFailureWhenCoursesIsUnavailable() throws Exception {
    UUID versionId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    when(visibility.skillKey(versionId)).thenReturn("private-review");
    when(visibility.owner("private-review")).thenReturn(UUID.randomUUID());
    when(visibility.courseIds("private-review")).thenReturn(java.util.List.of(courseId));
    doThrow(LlmErrorCode.SERVICE_UNAVAILABLE.exception("service unavailable"))
        .when(resourceAuthorization).requireCourseTeacher(courseId, actor);

    mvc.perform(get("/api/llm/evaluator-skill-versions/{id}/content", versionId))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("SKILL_DEPENDENCY_FAILURE"));
  }

  @Test
  void privateMetadataUpdateRejectsUnauthorizedThirdParty() throws Exception {
    UUID owner = UUID.randomUUID();
    UUID thirdParty = UUID.randomUUID();
    when(authorization.requirePermittedUser()).thenReturn(new CallerIdentity("gateway", thirdParty,
        "req-private-update", actor.traceparent()));
    when(visibility.owner("private-review")).thenReturn(owner);
    when(visibility.courseIds("private-review")).thenReturn(java.util.List.of());

    mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
            "/api/llm/evaluator-skills/private-review")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"Changed\",\"description\":\"\",\"visibility\":\"PRIVATE\"}"))
        .andExpect(status().isForbidden());
  }

  @Test
  void privateVersionCreationRejectsUnauthorizedFamilyThirdParty() throws Exception {
    rejectFamilyMutation("/api/llm/evaluator-skills/private-review/versions", "post",
        "{\"content_markdown\":\"# Safe\"}");
  }

  @Test
  void privateFavoriteRejectsUnauthorizedThirdParty() throws Exception {
    UUID versionId = privateVersionForThirdParty();
    mvc.perform(post("/api/llm/evaluator-skill-versions/{id}/favorite", versionId))
        .andExpect(status().isForbidden());
  }

  @Test
  void privateUnfavoriteRejectsUnauthorizedThirdParty() throws Exception {
    UUID versionId = privateVersionForThirdParty();
    mvc.perform(delete("/api/llm/evaluator-skill-versions/{id}/favorite", versionId))
        .andExpect(status().isForbidden());
  }

  @Test
  void privateFavoriteMigrationRejectsUnauthorizedThirdParty() throws Exception {
    rejectFamilyMutation("/api/llm/evaluator-skills/private-review/favorites/migrate"
        + "?from_skill_version_id=" + UUID.randomUUID() + "&to_skill_version_id=" + UUID.randomUUID(),
        "post", null);
  }

  @Test
  void privateTransitionRejectsUnauthorizedThirdParty() throws Exception {
    UUID versionId = privateVersionForThirdParty();
    mvc.perform(post("/api/llm/evaluator-skill-versions/{id}/transitions", versionId)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"target\":\"AVAILABLE\",\"reason\":\"review\"}"))
        .andExpect(status().isForbidden());
  }

  @Test
  void suspendedSkillCannotBeReactivatedByItsOwnerWithoutAdminAuthority() throws Exception {
    UUID versionId = UUID.randomUUID();
    UUID artifactId = UUID.randomUUID();
    when(visibility.skillKey(versionId)).thenReturn("review");
    when(visibility.owner("review")).thenReturn(actor.delegatedUserId());
    SkillVersion suspended = new SkillVersion(versionId, artifactId, 1, "# Safe", "a".repeat(64),
        SkillState.SUSPENDED, actor.delegatedUserId(), Instant.now(), Instant.now(), null);
    when(visibility.version(versionId)).thenReturn(java.util.Optional.of(
        new SkillVersionPort.SkillVersionWithMetadata(suspended, "Review", "", "PRIVATE",
            actor.delegatedUserId())));
    doThrow(LlmErrorCode.FORBIDDEN.exception("forbidden"))
        .when(resourceAuthorization).requireSkillAdministration(actor);

    mvc.perform(post("/api/llm/evaluator-skill-versions/{id}/transitions", versionId)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"target\":\"AVAILABLE\",\"reason\":\"reopen\"}"))
        .andExpect(status().isForbidden());
  }

  @Test
  void privateAttachmentRejectsUnauthorizedResource() throws Exception {
    UUID versionId = privateVersionForThirdParty();
    mvc.perform(post("/api/llm/courses/{course}/evaluator-skill-attachments", UUID.randomUUID())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"skill_version_ids\":[\"" + versionId + "\"]}"))
        .andExpect(status().isForbidden());
  }

  @Test
  void privateReplacementRejectsUnauthorizedThirdParty() throws Exception {
    UUID oldVersion = privateVersionForThirdParty();
    UUID replacement = UUID.randomUUID();
    when(visibility.skillKey(replacement)).thenReturn("private-review");
    mvc.perform(post("/api/llm/evaluator-skill-versions/{id}/replacements", oldVersion)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"failed_run_id\":\"" + UUID.randomUUID() + "\",\"old_skill_version_id\":\""
                + oldVersion + "\",\"replacement_skill_version_id\":\"" + replacement + "\"}"))
        .andExpect(status().isForbidden());
  }

  @Test
  void publicAvailableFavoriteRemainsAvailableToExternalCaller() throws Exception {
    UUID versionId = UUID.randomUUID();
    SkillVersion version = new SkillVersion(versionId, UUID.randomUUID(), 1, "# Safe",
        "a".repeat(64), SkillState.AVAILABLE, UUID.randomUUID(), Instant.now(), Instant.now(), null);
    when(visibility.version(versionId)).thenReturn(java.util.Optional.of(
        new SkillVersionPort.SkillVersionWithMetadata(version, "Public", "", "PUBLIC",
            version.createdByUserId())));
    mvc.perform(post("/api/llm/evaluator-skill-versions/{id}/favorite", versionId))
        .andExpect(status().isNoContent());
  }

  private UUID privateVersionForThirdParty() {
    UUID thirdParty = UUID.randomUUID();
    when(authorization.requirePermittedUser()).thenReturn(new CallerIdentity("gateway", thirdParty,
        "req-private-mutation", actor.traceparent()));
    UUID versionId = UUID.randomUUID();
    when(visibility.skillKey(versionId)).thenReturn("private-review");
    when(visibility.owner("private-review")).thenReturn(UUID.randomUUID());
    when(visibility.courseIds("private-review")).thenReturn(java.util.List.of());
    return versionId;
  }

  private void rejectFamilyMutation(String path, String method, String body) throws Exception {
    UUID thirdParty = UUID.randomUUID();
    when(authorization.requirePermittedUser()).thenReturn(new CallerIdentity("gateway", thirdParty,
        "req-private-family", actor.traceparent()));
    when(visibility.owner("private-review")).thenReturn(UUID.randomUUID());
    when(visibility.courseIds("private-review")).thenReturn(java.util.List.of());
    var request = post(path);
    mvc.perform(request.contentType(MediaType.APPLICATION_JSON)
            .content(body == null ? "" : body))
        .andExpect(status().isForbidden());
  }

  @Test
  void importWithACourseAttachesTheImportedSkillToThatCourse() throws Exception {
    UUID course = UUID.randomUUID();
    when(management.create(any())).thenReturn(result(SkillState.AVAILABLE));

    mvc.perform(multipart("/api/llm/evaluator-skills/import")
            .file(new MockMultipartFile("file", "importada.md", "text/markdown",
                IMPORT_FRONT_MATTER.getBytes(StandardCharsets.UTF_8)))
            .param("course_cohort_id", course.toString()))
        .andExpect(status().isCreated());

    verify(management).attach(argThat(command -> course.equals(command.courseId())
        && command.challengeId() == null && command.skillVersionIds().size() == 1));
  }

  @Test
  void importWithoutACourseStaysInTheCatalogAndIsNotAttached() throws Exception {
    when(management.create(any())).thenReturn(result(SkillState.AVAILABLE));

    mvc.perform(multipart("/api/llm/evaluator-skills/import")
            .file(new MockMultipartFile("file", "importada.md", "text/markdown",
                IMPORT_FRONT_MATTER.getBytes(StandardCharsets.UTF_8))))
        .andExpect(status().isCreated());

    verify(management, never()).attach(any());
  }

  private static SkillManagementUseCase.Result result(SkillState state) {
    return new SkillManagementUseCase.Result(UUID.randomUUID(), UUID.randomUUID(), "review",
        "Review", "", 1, "# Safe", "a".repeat(64), state, null, false);
  }
}
