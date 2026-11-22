package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.tokenizer.JtokkitContextBudgetEstimator;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillUsageQueryUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.application.skill.CourseSkillAttachmentService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillCatalogQueryService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillCloneService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillContextBudgetService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillManagementService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillTagService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillVisibilityService;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillCatalogTag;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillContextBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.UsagePage;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Endpoints de catálogo, tags, clones, import de versiones, transiciones, adjuntos, uso y
 * reemplazos de {@link VersionedSkillsController}, con los errores RFC 7807 de
 * {@link SkillProblemHandler} (400 validación, 403 autorización, 404, 503 dependencia).
 */
class VersionedSkillsControllerEndpointsTest {
  private static final String HASH = "a".repeat(64);
  private static final String KEY = "review";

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
      "gateway", UUID.randomUUID(), "req-1", "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01");
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    when(authorization.requirePermittedUser()).thenReturn(actor);
    when(visibility.courseIds(any())).thenReturn(List.of());
    when(visibility.latest(any())).thenReturn(Optional.empty());
    when(visibility.version(any())).thenReturn(Optional.empty());
    mvc = MockMvcBuilders.standaloneSetup(
            new VersionedSkillsController(management, usage, authorization,
                new SkillControllerServices(catalog, clones, tags, visibility, budget, attachments),
                resourceAuthorization))
        .setControllerAdvice(new SkillProblemHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .build();
  }

  @Test
  void catalogSearchesTheCourseScopeWithAllFilters() throws Exception {
    UUID course = UUID.randomUUID();
    UUID author = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();
    when(catalog.search(any())).thenReturn(List.of(new SkillCatalogPort.CatalogEntry(versionId,
        UUID.randomUUID(), KEY, "Review", "Revisa", "PUBLIC", "AVAILABLE", author, 2,
        List.of("java"), 4)));

    mvc.perform(get("/api/llm/evaluator-skill-catalog")
            .param("course_cohort_id", course.toString())
            .param("author_id", author.toString())
            .param("text", "rev").param("tag", "java").param("visibility", "PUBLIC"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].skill_key").value(KEY));

    verify(resourceAuthorization).requireCourseTeacher(course, actor);
    verify(catalog).search(new SkillCatalogPort.CatalogQuery(course, "rev", "java", "PUBLIC", null,
        author, "COURSE"));
  }

  @Test
  void catalogWithoutCourseSearchesThePublicScope() throws Exception {
    when(catalog.search(any())).thenReturn(List.of());

    mvc.perform(get("/api/llm/evaluator-skill-catalog").param("course_cohort_id", " "))
        .andExpect(status().isOk());

    verify(catalog).search(new SkillCatalogPort.CatalogQuery(null, null, null, null, null, null,
        "GLOBAL_PUBLIC"));
  }

  @Test
  void catalogRejectsMalformedUuidFilters() throws Exception {
    mvc.perform(get("/api/llm/evaluator-skill-catalog").param("author_id", "no-es-uuid"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("SKILL_REQUEST_INVALID"));
  }

  @Test
  void courseReadMapsCoursesFailuresTo403And503() throws Exception {
    UUID forbidden = UUID.randomUUID();
    UUID unavailable = UUID.randomUUID();
    doThrow(LlmErrorCode.FORBIDDEN.exception("forbidden"))
        .when(resourceAuthorization).requireCourseTeacher(forbidden, actor);
    doThrow(LlmErrorCode.BAD_GATEWAY.exception("bad gateway"))
        .when(resourceAuthorization).requireCourseTeacher(unavailable, actor);

    mvc.perform(get("/api/llm/evaluator-skill-tags").param("course_cohort_id", forbidden.toString()))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/llm/courses/{course}/evaluator-skill-usage", unavailable))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("SKILL_DEPENDENCY_FAILURE"));
  }

  @Test
  void clonesAPublicVersionAsAPrivateCopy() throws Exception {
    UUID source = UUID.randomUUID();
    SkillVersion clone = version(UUID.randomUUID(), SkillState.AVAILABLE, actor.delegatedUserId());
    when(clones.clone(source, "review-copy", actor.delegatedUserId(), "req-c", "trace-c"))
        .thenReturn(clone);

    mvc.perform(post("/api/llm/evaluator-skill-versions/{id}/clones", source)
            .header("X-Request-Id", "req-c").header("traceparent", "trace-c")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"target_skill_key\":\"review-copy\"}"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.skill_key").value("review-copy"));
  }

  @Test
  void reordersTheCourseCatalogAfterMutationAuthorization() throws Exception {
    UUID course = UUID.randomUUID();
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();

    mvc.perform(put("/api/llm/courses/{course}/evaluator-skill-catalog/order", course)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"skill_version_ids\":[\"" + first + "\",\"" + second + "\"]}"))
        .andExpect(status().isNoContent());

    verify(resourceAuthorization).requireCourseMutation(course, actor);
    verify(catalog).reorder(course, List.of(first, second), actor.delegatedUserId());
  }

  @Test
  void reorderMapsCoursesOutageTo503() throws Exception {
    UUID course = UUID.randomUUID();
    doThrow(LlmErrorCode.SERVICE_UNAVAILABLE.exception("service unavailable"))
        .when(resourceAuthorization).requireCourseMutation(course, actor);

    mvc.perform(put("/api/llm/courses/{course}/evaluator-skill-catalog/order", course)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"skill_version_ids\":[\"" + UUID.randomUUID() + "\"]}"))
        .andExpect(status().isServiceUnavailable());
    verify(catalog, never()).reorder(any(), any(), any());
  }

  @Test
  void listsTagsAndPromotesThem() throws Exception {
    SkillCatalogTag tag = new SkillCatalogTag(UUID.randomUUID(), "java", "Java",
        SkillCatalogTag.TagType.CENTRAL);
    when(tags.list("GLOBAL_PUBLIC", null)).thenReturn(List.of(tag));
    when(tags.promote("java", "Java", actor.delegatedUserId())).thenReturn(tag);

    mvc.perform(get("/api/llm/evaluator-skill-tags"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].name").value("java"));
    mvc.perform(post("/api/llm/evaluator-skill-tags/promote")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"java\",\"display_name\":\"Java\"}"))
        .andExpect(status().isOk());
    verify(tags).promote("java", "Java", actor.delegatedUserId());
  }

  @Test
  void estimatesTheContextBudgetLocally() throws Exception {
    when(budget.estimate(eq("gpt-x"), any())).thenReturn(
        new SkillContextBudget("gpt-x", 120, 8000, Map.of("skills", 120L), false));

    mvc.perform(post("/api/llm/evaluator-skill-context/estimate").param("model", "gpt-x")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"skills\":\"# skill\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.model").value("gpt-x"))
        .andExpect(jsonPath("$.estimated_tokens").value(120))
        .andExpect(jsonPath("$.limit_tokens").value(8000))
        .andExpect(jsonPath("$.components.skills").value(120))
        .andExpect(jsonPath("$.exact_tokenizer").value(false))
        .andExpect(jsonPath("$.within_limit").value(true));
    verify(budget).estimate(eq("gpt-x"), any());
  }

  @Test
  void gptOssReturnsAnAdvisoryEstimateWithoutRejectingLongValidContent() throws Exception {
    var estimator = new SkillContextBudgetService(new JtokkitContextBudgetEstimator(), 8192);
    String model = "openai/gpt-oss-120b";
    when(budget.estimate(eq(model), any())).thenAnswer(call -> estimator.estimate(model, call.getArgument(1)));

    mvc.perform(post("/api/llm/evaluator-skill-context/estimate").param("model", model)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"skills\":\"" + "hello world ".repeat(1000) + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.estimated_tokens").value(2001))
        .andExpect(jsonPath("$.limit_tokens").value(8192))
        .andExpect(jsonPath("$.components.skills").value(2001))
        .andExpect(jsonPath("$.exact_tokenizer").value(false))
        .andExpect(jsonPath("$.within_limit").value(true));
    mvc.perform(post("/api/llm/evaluator-skill-context/estimate").param("model", model)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"skills\":\"" + "😀".repeat(9000) + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.estimated_tokens").value(9000))
        .andExpect(jsonPath("$.exact_tokenizer").value(false))
        .andExpect(jsonPath("$.within_limit").value(false));
  }

  @Test
  void importsAVersionForTheOwnedFamilyAndRejectsMismatchedKeys() throws Exception {
    UUID course = UUID.randomUUID();
    when(visibility.owner(KEY)).thenReturn(actor.delegatedUserId());
    when(management.createVersion(any())).thenReturn(result());

    mvc.perform(multipart("/api/llm/evaluator-skills/{key}/versions/import", KEY)
            .file(markdown(KEY)).param("course_cohort_id", course.toString()))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.skill_key").value(KEY));
    mvc.perform(multipart("/api/llm/evaluator-skills/{key}/versions/import", KEY)
            .file(markdown("otra-skill")).param("course_cohort_id", course.toString()))
        .andExpect(status().isBadRequest());
  }

  @Test
  void importingIntoAForeignFamilyOrScopeFallsBackToAdminAuthority() throws Exception {
    UUID course = UUID.randomUUID();
    when(visibility.owner(KEY)).thenReturn(UUID.randomUUID());
    doThrow(LlmErrorCode.FORBIDDEN.exception("forbidden"))
        .when(resourceAuthorization).requireCourseMutation(course, actor);
    when(management.createVersion(any())).thenReturn(result());

    mvc.perform(multipart("/api/llm/evaluator-skills/{key}/versions/import", KEY)
            .file(markdown(KEY)).param("course_cohort_id", course.toString()))
        .andExpect(status().isCreated());
    mvc.perform(multipart("/api/llm/evaluator-skills/{key}/versions/import", KEY)
            .file(markdown(KEY)))
        .andExpect(status().isCreated());

    verify(resourceAuthorization, times(4)).requireSkillAdministration(actor);
  }

  @Test
  void createsVersionsAndUpdatesMetadataForTheOwner() throws Exception {
    UUID course = UUID.randomUUID();
    when(visibility.owner(KEY)).thenReturn(actor.delegatedUserId());
    when(visibility.courseIds(KEY)).thenReturn(List.of(course));
    when(management.createVersion(any())).thenReturn(result());
    when(management.updateMetadata(any())).thenReturn(result());

    mvc.perform(post("/api/llm/evaluator-skills/{key}/versions", KEY)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"content_markdown\":\"# v2\",\"version_number\":2,"
                + "\"course_cohort_id\":\"" + course + "\"}"))
        .andExpect(status().isCreated());
    mvc.perform(patch("/api/llm/evaluator-skills/{key}", KEY).header("If-Match", "1")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"Nuevo\",\"visibility\":\"PRIVATE\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.skill_key").value(KEY));

    verify(management).createVersion(new SkillManagementUseCase.CreateVersionCommand(
        KEY, "# v2", 2, actor.delegatedUserId(), course));
    verify(management).updateMetadata(new SkillManagementUseCase.UpdateMetadataCommand(
        KEY, "Nuevo", null, "PRIVATE", actor.delegatedUserId(), "1"));
  }

  @Test
  void suspendedFamiliesOnlyMutateWithAdminAuthority() throws Exception {
    when(visibility.owner(KEY)).thenReturn(actor.delegatedUserId());
    when(visibility.latest(KEY)).thenReturn(Optional.of(metadata(
        version(UUID.randomUUID(), SkillState.SUSPENDED, actor.delegatedUserId()), "PRIVATE")));
    doThrow(LlmErrorCode.FORBIDDEN.exception("forbidden"))
        .when(resourceAuthorization).requireSkillAdministration(actor);

    mvc.perform(patch("/api/llm/evaluator-skills/{key}", KEY)
            .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Nuevo\"}"))
        .andExpect(status().isForbidden());
    verify(management, never()).updateMetadata(any());
  }

  @Test
  void visibilityChangeFailsWhenTheFamilyHasNoVersions() throws Exception {
    when(visibility.owner(KEY)).thenReturn(actor.delegatedUserId());
    when(visibility.change(any())).thenReturn(
        new SkillVersionPort.SkillMetadata("Review", "", "PRIVATE"));
    when(management.versions(KEY)).thenReturn(List.of());

    mvc.perform(patch("/api/llm/evaluator-skills/{key}/visibility", KEY)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"Review\",\"visibility\":\"PRIVATE\"}"))
        .andExpect(status().isNotFound());
  }

  @Test
  void contentOfAnUnknownVersionIsForbidden() throws Exception {
    mvc.perform(get("/api/llm/evaluator-skill-versions/{id}/content", UUID.randomUUID()))
        .andExpect(status().isForbidden());
  }

  @Test
  void unfavoritesAndMigratesPublicFavorites() throws Exception {
    UUID from = UUID.randomUUID();
    UUID to = UUID.randomUUID();
    when(visibility.version(from)).thenReturn(Optional.of(metadata(
        version(from, SkillState.AVAILABLE, UUID.randomUUID()), "PUBLIC")));
    when(visibility.latest(KEY)).thenReturn(Optional.of(metadata(
        version(to, SkillState.AVAILABLE, UUID.randomUUID()), "PUBLIC")));

    mvc.perform(delete("/api/llm/evaluator-skill-versions/{id}/favorite", from))
        .andExpect(status().isNoContent());
    mvc.perform(post("/api/llm/evaluator-skills/{key}/favorites/migrate", KEY)
            .param("from_skill_version_id", from.toString())
            .param("to_skill_version_id", to.toString()))
        .andExpect(status().isNoContent());

    verify(management).unfavorite(new SkillManagementUseCase.FavoriteCommand(
        actor.delegatedUserId(), from));
    verify(management).migrateFavorite(new SkillManagementUseCase.FavoriteMigrationCommand(
        KEY, actor.delegatedUserId(), from, to));
  }

  @Test
  void privateFavoriteFamilyMigrationIsAllowedForTheOwner() throws Exception {
    when(visibility.owner(KEY)).thenReturn(actor.delegatedUserId());

    mvc.perform(post("/api/llm/evaluator-skills/{key}/favorites/migrate", KEY)
            .param("from_skill_version_id", UUID.randomUUID().toString())
            .param("to_skill_version_id", UUID.randomUUID().toString()))
        .andExpect(status().isNoContent());
  }

  @Test
  void privateFavoriteFamilyMigrationWithoutOwnershipIsForbidden() throws Exception {
    when(visibility.owner(KEY)).thenReturn(UUID.randomUUID());
    when(visibility.latest(KEY)).thenReturn(Optional.of(metadata(
        version(UUID.randomUUID(), SkillState.AVAILABLE, UUID.randomUUID()), "PRIVATE")));
    when(visibility.courseIds(KEY)).thenReturn(List.of());

    mvc.perform(post("/api/llm/evaluator-skills/{key}/favorites/migrate", KEY)
            .param("from_skill_version_id", UUID.randomUUID().toString())
            .param("to_skill_version_id", UUID.randomUUID().toString()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SKILL_FORBIDDEN"));

    verify(management, never()).migrateFavorite(any());
  }

  @Test
  void transitionRejectsUnknownTargetsAndReactivationNeedsAdmin() throws Exception {
    UUID versionId = UUID.randomUUID();
    when(visibility.skillKey(versionId)).thenReturn(KEY);
    when(visibility.owner(KEY)).thenReturn(actor.delegatedUserId());
    when(visibility.version(versionId)).thenReturn(Optional.of(metadata(
        version(versionId, SkillState.SUSPENDED, actor.delegatedUserId()), "PRIVATE")));
    when(management.transition(any())).thenReturn(result());

    mvc.perform(post("/api/llm/evaluator-skill-versions/{id}/transitions", versionId)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"target\":\"volando\",\"reason\":\"x\"}"))
        .andExpect(status().isBadRequest());
    mvc.perform(post("/api/llm/evaluator-skill-versions/{id}/transitions", versionId)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"target\":\" available \",\"reason\":\"REVIEWED\"}"))
        .andExpect(status().isOk());
    verify(resourceAuthorization).requireSkillAdministration(actor);
  }

  @Test
  void attachesPublicOwnedAndCourseCatalogVersions() throws Exception {
    UUID course = UUID.randomUUID();
    UUID publicVersion = UUID.randomUUID();
    UUID ownedVersion = UUID.randomUUID();
    UUID catalogVersion = UUID.randomUUID();
    when(visibility.skillKey(any())).thenReturn(KEY);
    when(visibility.version(publicVersion)).thenReturn(Optional.of(metadata(
        version(publicVersion, SkillState.AVAILABLE, UUID.randomUUID()), "PUBLIC")));
    when(visibility.version(ownedVersion)).thenReturn(Optional.of(metadata(
        version(ownedVersion, SkillState.AVAILABLE, actor.delegatedUserId()), "PRIVATE")));
    when(visibility.version(catalogVersion)).thenReturn(Optional.of(new
        SkillVersionPort.SkillVersionWithMetadata(
            version(catalogVersion, SkillState.AVAILABLE, null), "Review", "", "PRIVATE", null)));
    when(visibility.courseIds(KEY)).thenReturn(List.of(course));
    when(management.attach(any())).thenReturn(List.of(result()));

    mvc.perform(post("/api/llm/courses/{course}/evaluator-skill-attachments", course)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"skill_version_ids\":[\"" + publicVersion + "\",\"" + ownedVersion
                + "\",\"" + catalogVersion + "\"]}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].skill_key").value(KEY));
  }

  @Test
  void catalogWithIncludeOwnAsksForThePublicAndTheCallersPrivateSkills() throws Exception {
    when(catalog.searchWithOwn(any(), any())).thenReturn(List.of(new SkillCatalogPort.CatalogEntry(
        UUID.randomUUID(), UUID.randomUUID(), KEY, "Review", "Revisa", "PRIVATE", "AVAILABLE",
        actor.delegatedUserId(), 0, List.of(), 3)));

    mvc.perform(get("/api/llm/evaluator-skill-catalog").param("include_own", "true"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].version").value(3));

    verify(catalog).searchWithOwn(new SkillCatalogPort.CatalogQuery(null, null, null, null, null,
        null, "GLOBAL_PUBLIC"), actor.delegatedUserId());
  }

  @Test
  void listsTheActiveVersionsOfACourseWithoutContent() throws Exception {
    UUID course = UUID.randomUUID();
    when(attachments.active(course)).thenReturn(List.of(result()));

    mvc.perform(get("/api/llm/courses/{course}/evaluator-skill-attachments", course))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].skill_key").value(KEY))
        .andExpect(jsonPath("$[0].content_markdown").doesNotExist());

    verify(resourceAuthorization).requireCourseTeacher(course, actor);
  }

  @Test
  void replacingTheActiveSetReturnsItAndWarnsWhenARecalibrationIsNeeded() throws Exception {
    UUID course = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();
    when(visibility.skillKey(any())).thenReturn(KEY);
    when(visibility.version(versionId)).thenReturn(Optional.of(metadata(
        version(versionId, SkillState.AVAILABLE, UUID.randomUUID()), "PUBLIC")));
    when(attachments.replace(course, List.of(versionId))).thenReturn(
        new CourseSkillAttachmentService.Replacement(List.of(result()), true));

    mvc.perform(put("/api/llm/courses/{course}/evaluator-skill-attachments", course)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"skill_version_ids\":[\"" + versionId + "\"]}"))
        .andExpect(status().isOk())
        .andExpect(header().string("X-Recalibration-Required", "true"))
        .andExpect(jsonPath("$[0].skill_key").value(KEY));

    verify(resourceAuthorization).requireCourseMutation(course, actor);
  }

  @Test
  void replacingWithAnEmptySetClearsItWithoutTheWarning() throws Exception {
    UUID course = UUID.randomUUID();
    when(attachments.replace(course, List.of())).thenReturn(
        new CourseSkillAttachmentService.Replacement(List.of(), false));

    mvc.perform(put("/api/llm/courses/{course}/evaluator-skill-attachments", course)
            .contentType(MediaType.APPLICATION_JSON).content("{\"skill_version_ids\":[]}"))
        .andExpect(status().isOk())
        .andExpect(header().doesNotExist("X-Recalibration-Required"))
        .andExpect(jsonPath("$").isEmpty());
  }

  @Test
  void replacingWithAnUnknownVersionIsNotFoundAndWithoutIdsIsABadRequest() throws Exception {
    UUID missing = UUID.randomUUID();
    when(management.content(missing)).thenThrow(
        new SkillManagementService.SkillNotFoundException("SKILL_VERSION_NOT_FOUND"));

    mvc.perform(put("/api/llm/courses/{course}/evaluator-skill-attachments", UUID.randomUUID())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"skill_version_ids\":[\"" + missing + "\"]}"))
        .andExpect(status().isNotFound());
    mvc.perform(put("/api/llm/courses/{course}/evaluator-skill-attachments", UUID.randomUUID())
            .contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void attachingAnUnknownVersionIsForbidden() throws Exception {
    mvc.perform(post("/api/llm/courses/{course}/evaluator-skill-attachments", UUID.randomUUID())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"skill_version_ids\":[\"" + UUID.randomUUID() + "\"]}"))
        .andExpect(status().isForbidden());
  }

  @Test
  void returnsCourseUsageFacts() throws Exception {
    UUID course = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();
    when(usage.find(new SkillUsageQueryUseCase.UsageQuery(course, null, versionId, true,
        actor.delegatedUserId(), new UsagePage(10, 20))))
        .thenReturn(List.of(new SkillUsageQueryUseCase.UsageView(
            versionId, course, null, null, UUID.randomUUID(), "EVALUATION", HASH, Instant.now())));

    mvc.perform(get("/api/llm/courses/{course}/evaluator-skill-usage", course)
            .param("skill_version_id", versionId.toString())
            .param("include_historical", "true")
            .param("limit", "10")
            .param("offset", "20"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].usage_kind").value("EVALUATION"));
  }

  @Test
  void usageWithoutPageParamsAppliesTheDefaultWindow() throws Exception {
    UUID course = UUID.randomUUID();
    when(usage.find(new SkillUsageQueryUseCase.UsageQuery(course, null, null, false,
        actor.delegatedUserId(), new UsagePage(null, null)))).thenReturn(List.of());

    mvc.perform(get("/api/llm/courses/{course}/evaluator-skill-usage", course))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").isEmpty());
  }

  @Test
  void usageWithAnOutOfRangePageIsABadRequest() throws Exception {
    UUID course = UUID.randomUUID();
    when(usage.find(org.mockito.ArgumentMatchers.any()))
        .thenThrow(new SkillManagementService.SkillRequestInvalidException("limit invalido"));

    mvc.perform(get("/api/llm/courses/{course}/evaluator-skill-usage", course)
            .param("limit", "501"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void usageWithANonNumericPageIsABadRequestAndNeverReachesTheUseCase() throws Exception {
    UUID course = UUID.randomUUID();

    mvc.perform(get("/api/llm/courses/{course}/evaluator-skill-usage", course)
            .param("limit", "abc"))
        .andExpect(status().isBadRequest());
    org.mockito.Mockito.verify(usage, org.mockito.Mockito.never())
        .find(org.mockito.ArgumentMatchers.any());
  }

  @Test
  void replacementMustMatchThePathAndBothVersionsMustBeVisible() throws Exception {
    UUID oldVersion = UUID.randomUUID();
    UUID replacement = UUID.randomUUID();
    UUID run = UUID.randomUUID();
    when(visibility.skillKey(any())).thenReturn(KEY);
    when(visibility.owner(KEY)).thenReturn(actor.delegatedUserId());
    when(management.replace(any())).thenReturn(result());

    mvc.perform(post("/api/llm/evaluator-skill-versions/{id}/replacements", UUID.randomUUID())
            .contentType(MediaType.APPLICATION_JSON)
            .content(replacementBody(run, oldVersion, replacement)))
        .andExpect(status().isBadRequest());
    mvc.perform(post("/api/llm/evaluator-skill-versions/{id}/replacements", oldVersion)
            .contentType(MediaType.APPLICATION_JSON)
            .content(replacementBody(run, oldVersion, replacement)))
        .andExpect(status().isCreated());

    verify(management).replace(new SkillManagementUseCase.ReplacementCommand(run, oldVersion,
        replacement, actor.delegatedUserId()));
  }

  @Test
  void courseTeachersOfTheFamilyCanReadAndOutagesAreReported() throws Exception {
    UUID course = UUID.randomUUID();
    when(visibility.owner(KEY)).thenReturn(UUID.randomUUID());
    when(visibility.courseIds(KEY)).thenReturn(List.of(course));
    when(management.versions(KEY)).thenReturn(List.of(result()));

    mvc.perform(get("/api/llm/evaluator-skills/{key}/versions", KEY))
        .andExpect(status().isOk());

    doThrow(LlmErrorCode.TIMEOUT.exception("timeout"))
        .when(resourceAuthorization).requireCourseTeacher(course, actor);
    mvc.perform(get("/api/llm/evaluator-skills/{key}/versions", KEY))
        .andExpect(status().isServiceUnavailable());
  }

  private static String replacementBody(UUID run, UUID oldVersion, UUID replacement) {
    return "{\"failed_run_id\":\"" + run + "\",\"old_skill_version_id\":\"" + oldVersion
        + "\",\"replacement_skill_version_id\":\"" + replacement + "\"}";
  }

  private static MockMultipartFile markdown(String key) {
    return new MockMultipartFile("file", "SKILL.md", "text/markdown",
        ("---\nskill_key: " + key + "\nname: Review\nvisibility: PRIVATE\n---\n# Safe")
            .getBytes(StandardCharsets.UTF_8));
  }

  private static SkillVersion version(UUID id, SkillState state, UUID author) {
    return new SkillVersion(id, UUID.randomUUID(), 1, "# Safe", HASH, state, author,
        Instant.now(), null, null);
  }

  private static SkillVersionPort.SkillVersionWithMetadata metadata(SkillVersion version,
      String visibility) {
    return new SkillVersionPort.SkillVersionWithMetadata(version, "Review", "", visibility,
        version.createdByUserId());
  }

  private static SkillManagementUseCase.Result result() {
    return new SkillManagementUseCase.Result(UUID.randomUUID(), UUID.randomUUID(), KEY,
        "Review", "", 1, "# Safe", HASH, SkillState.AVAILABLE, null, false);
  }
}
