package ar.edu.utn.frc.tup.piv.llm.application.service;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluationPresetRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluationPresetRepository.ClonedDraft;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluationPresetRepository.GoldenSetSource;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluationPresetRepository.RubricSource;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService.ClonedRubric;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService.PublishPresetCommand;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService.PresetSources;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetVisibility;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

class EvaluationPresetServiceTest {
  private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
  private final EvaluationPresetRepository presets = mock(EvaluationPresetRepository.class);
  private final IdempotencyRepository idempotency = mock(IdempotencyRepository.class);
  private final AuditRepository audit = mock(AuditRepository.class);
  private final CourseMembershipPort memberships = mock(CourseMembershipPort.class);
  private final EvaluationPresetService service =
      new EvaluationPresetService(presets, idempotency, audit, memberships, mapper);

  private final CallerIdentity actor =
      new CallerIdentity("admin-service", UUID.randomUUID(), "req-1", null);
  private final UUID sourceCourse = UUID.randomUUID();
  private final UUID rubricId = UUID.randomUUID();
  private final UUID goldenSetId = UUID.randomUUID();
  private final UUID key = UUID.randomUUID();

  private static void assertPagingError(Throwable error, Map<String, Object> expected) {
    assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(((CodedException) error).errors()).containsExactly(expected);
  }

  @Test
  void listRejectsInvalidPaging() {
    assertThatThrownBy(() -> service.findAvailable(actor, null, -1, 20))
        .satisfies(error -> assertPagingError(error, Map.of("field", "page", "code",
            "VALIDATION_OUT_OF_RANGE", "params", Map.of("min", 0))))
        .hasMessage("page debe ser >= 0 y size entre 1 y 100");
    assertThatThrownBy(() -> service.findAvailable(actor, null, 0, 0))
        .satisfies(error -> assertPagingError(error, Map.of("field", "size", "code",
            "VALIDATION_OUT_OF_RANGE", "params", Map.of("min", 1, "max", 100))));
    assertThatThrownBy(() -> service.findAvailable(actor, null, 0, 101))
        .satisfies(error -> assertPagingError(error, Map.of("field", "size", "code",
            "VALIDATION_OUT_OF_RANGE", "params", Map.of("min", 1, "max", 100))));
    verifyNoInteractions(presets);
  }

  @Test
  void listSkipsTheItemsQueryWhenNothingIsVisible() {
    when(presets.countAvailable(actor.delegatedUserId(), List.of(), "java")).thenReturn(0);

    var page = service.findAvailable(actor, "java", 0, 20);

    assertThat(page.items()).isEmpty();
    assertThat(page.total()).isZero();
    verify(presets, never()).findAvailable(any(), any(), any(), anyInt(), anyInt());
  }

  @Test
  void listReturnsTheVisibleItemsWithTheirTotal() {
    var summary =
        new PresetSummary(UUID.randomUUID(), "Plantilla", "Ana", PresetVisibility.PUBLIC, 2, 3, Instant.now());
    when(presets.countAvailable(actor.delegatedUserId(), List.of(), null)).thenReturn(1);
    when(presets.findAvailable(actor.delegatedUserId(), List.of(), null, 1, 10)).thenReturn(List.of(summary));

    var page = service.findAvailable(actor, null, 1, 10);

    assertThat(page.items()).containsExactly(summary);
    assertThat(page.total()).isEqualTo(1);
    assertThat(page.page()).isEqualTo(1);
    assertThat(page.size()).isEqualTo(10);
  }

  @Test
  void listingWithoutCourseIdDoesNotQueryMembershipsAndPassesEmptyCourseFilter() {
    var summary = new PresetSummary(
        UUID.randomUUID(), "Public preset", "Ana", PresetVisibility.PUBLIC, 2, 3, Instant.now());
    when(presets.countAvailable(actor.delegatedUserId(), List.of(), null)).thenReturn(1);
    when(presets.findAvailable(actor.delegatedUserId(), List.of(), null, 0, 20))
        .thenReturn(List.of(summary));

    var page = service.findAvailable(actor, null, 0, 20);

    assertThat(page.items()).containsExactly(summary);
    verifyNoInteractions(memberships);
  }

  @Test
  void coursePresetListingRequiresActiveTeacherMembershipAndFiltersToThatCourse() {
    var summary = new PresetSummary(
        UUID.randomUUID(), "Course preset", "Ana", PresetVisibility.COURSE, 2, 3, Instant.now());
    when(memberships.membership(sourceCourse, actor.delegatedUserId(), actor))
        .thenReturn(new Membership("TEACHER", "ACTIVE"));
    when(presets.countAvailable(actor.delegatedUserId(), List.of(sourceCourse), null)).thenReturn(1);
    when(presets.findAvailable(actor.delegatedUserId(), List.of(sourceCourse), null, 0, 20))
        .thenReturn(List.of(summary));

    var page = service.findAvailable(actor, sourceCourse, null, 0, 20);

    assertThat(page.items()).containsExactly(summary);
    verify(memberships).membership(sourceCourse, actor.delegatedUserId(), actor);
  }

  @Test
  void coursePresetListingRejectsNonTeacherMembership() {
    when(memberships.membership(sourceCourse, actor.delegatedUserId(), actor))
        .thenReturn(new Membership("STUDENT", "ACTIVE"));

    assertThatThrownBy(() -> service.findAvailable(actor, sourceCourse, null, 0, 20))
        .isInstanceOf(EvaluationPresetService.CourseVisibilityException.class);
    verify(presets, never()).countAvailable(any(), any(), any());
  }

  @Test
  void findByIdReturnsAVisiblePresetOr404() {
    PresetDetail preset = preset(null);
    when(presets.findByIdAndVisible(preset.id(), actor.delegatedUserId(), List.of())).thenReturn(Optional.of(preset));

    assertThat(service.findById(preset.id(), actor)).isEqualTo(preset);
    assertThatThrownBy(() -> service.findById(UUID.randomUUID(), actor))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void publishReplaysTheStoredResponseForARepeatedKey() {
    PresetDetail stored = preset(null);
    when(idempotency.replay(eq("evaluation_preset.publish"), eq(actor), eq(key), anyString()))
        .thenReturn(Optional.of(mapper.valueToTree(stored)));

    PresetDetail result = service.publish(command(null), actor, key);

    assertThat(result.id()).isEqualTo(stored.id());
    verifyNoInteractions(presets, audit);
  }

  @Test
  void publishRejectsARubricThatIsNotAPublishedModularOne() {
    when(presets.findPublishedModularRubric(rubricId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.publish(command(null), actor, key))
        .satisfies(
            error ->
                assertCoded(
                    error, "LLM_PRESET_SOURCE_RUBRIC_INVALID", HttpStatus.UNPROCESSABLE_ENTITY))
        .hasMessageContaining("modular publicada");
    verify(presets, never()).save(any());
  }

  @Test
  void publishRequiresAnActiveTeacherOfTheSourceCourse() {
    when(presets.findPublishedModularRubric(rubricId)).thenReturn(Optional.of(rubricSource("Guía")));
    when(memberships.membership(sourceCourse, actor.delegatedUserId(), actor))
        .thenReturn(new Membership("STUDENT", "ACTIVE"));

    assertThatThrownBy(() -> service.publish(command(null), actor, key))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> {
              assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(403);
              assertThat(e.code()).isEqualTo("LLM_COURSE_NOT_TEACHER");
              assertThat(e.params()).containsEntry("courseId", sourceCourse.toString());
            });
    verify(presets, never()).save(any());
  }

  @Test
  void publishRejectsAReadOnlyTeacherOfTheSourceCourse() {
    when(presets.findPublishedModularRubric(rubricId)).thenReturn(Optional.of(rubricSource("Guía")));
    when(memberships.membership(sourceCourse, actor.delegatedUserId(), actor))
        .thenReturn(new Membership("PROFESSOR_READ_ONLY", "ACTIVE", true, true));

    assertThatThrownBy(() -> service.publish(command(null), actor, key))
        .satisfies(e -> assertCoded(e, "LLM_COURSE_NOT_TEACHER", HttpStatus.FORBIDDEN,
            Map.of("courseId", sourceCourse.toString())));
    verify(presets, never()).save(any());
  }

  @Test
  void publishRejectsATeacherWithoutWriteAccessToTheSourceCourse() {
    when(presets.findPublishedModularRubric(rubricId)).thenReturn(Optional.of(rubricSource("Guía")));
    when(memberships.membership(sourceCourse, actor.delegatedUserId(), actor))
        .thenReturn(new Membership("PROFESSOR", "ACTIVE", true, false));

    assertThatThrownBy(() -> service.publish(command(null), actor, key))
        .satisfies(e -> assertCoded(e, "LLM_COURSE_NOT_TEACHER", HttpStatus.FORBIDDEN,
            Map.of("courseId", sourceCourse.toString())));
    verify(presets, never()).save(any());
  }

  @Test
  void publishRejectsAGoldenSetThatIsNotPublished() {
    givenTeacherWithRubric();
    when(presets.findPublishedGoldenSet(goldenSetId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.publish(command(goldenSetId), actor, key))
        .satisfies(
            error ->
                assertCoded(
                    error,
                    "LLM_GOLDEN_SET_NOT_PUBLISHED",
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    Map.of("goldenSetId", goldenSetId.toString())))
        .hasMessageContaining("Golden Set origen");
    verify(presets, never()).save(any());
  }

  @Test
  void publishRejectsAGoldenSetFromAnotherCourse() {
    givenTeacherWithRubric();
    when(presets.findPublishedGoldenSet(goldenSetId))
        .thenReturn(Optional.of(new GoldenSetSource(UUID.randomUUID(), mapper.createArrayNode())));

    assertThatThrownBy(() -> service.publish(command(goldenSetId), actor, key))
        .satisfies(
            error ->
                assertCoded(
                    error, "LLM_RESOURCES_COURSE_MISMATCH", HttpStatus.UNPROCESSABLE_ENTITY))
        .hasMessageContaining("mismo curso");
    verify(presets, never()).save(any());
  }

  @Test
  void publishRejectsSnapshotsLargerThan256Kb() {
    when(presets.findPublishedModularRubric(rubricId))
        .thenReturn(Optional.of(rubricSource("x".repeat(256 * 1024))));
    givenTeacher();

    assertThatThrownBy(() -> service.publish(command(null), actor, key))
        .isInstanceOf(EvaluationPresetService.SnapshotSizeException.class);
    verify(presets, never()).save(any());
  }

  @Test
  void publishStoresBothSnapshotsAuditsAndCompletesTheKey() {
    givenTeacherWithRubric();
    JsonNode cases = mapper.createArrayNode().add(mapper.createObjectNode().put("reviewState", "REVIEWED"));
    when(presets.findPublishedGoldenSet(goldenSetId))
        .thenReturn(Optional.of(new GoldenSetSource(sourceCourse, cases)));

    PresetDetail created = service.publish(command(goldenSetId), actor, key);

    ArgumentCaptor<PresetDetail> saved = ArgumentCaptor.forClass(PresetDetail.class);
    verify(presets).save(saved.capture());
    assertThat(saved.getValue()).isEqualTo(created);
    assertThat(created.title()).isEqualTo("Plantilla Java");
    assertThat(created.authorName()).isEqualTo("Ana");
    assertThat(created.authorUserId()).isEqualTo(actor.delegatedUserId());
    assertThat(created.rubricSnapshot().path("kind").asText()).isEqualTo("MODULAR_CUSTOM");
    assertThat(created.rubricSnapshot().path("name").asText()).isEqualTo("Rúbrica origen");
    assertThat(created.rubricSnapshot().path("dimensions")).hasSize(1);
    assertThat(created.suggestedUserPrompt()).isEqualTo("Guía");
    assertThat(created.goldenSetSnapshot().path("cases")).isEqualTo(cases);
    ArgumentCaptor<String> details = ArgumentCaptor.forClass(String.class);
    verify(audit).record(eq("PUBLISH"), eq("evaluation_preset"), eq(created.id()), eq(actor), details.capture());
    assertThat(details.getValue()).contains(sourceCourse.toString(), goldenSetId.toString());
    verify(idempotency).complete(eq("evaluation_preset.publish"), eq(actor), eq(key), eq(created.id()), any());
  }

  @Test
  void publishCourseVisibilityRequiresCourseAndActiveTeacher() {
    PublishPresetCommand missingCourse = new PublishPresetCommand(
        "T", "D", "Ana", PresetVisibility.COURSE, null, new PresetSources(rubricId, null));
    assertThatThrownBy(() -> service.publish(missingCourse, actor, key))
        .isInstanceOf(EvaluationPresetService.InvalidPresetVisibilityException.class);

    UUID courseId = UUID.randomUUID();
    PublishPresetCommand courseCommand = new PublishPresetCommand(
        "T", "D", "Ana", PresetVisibility.COURSE, courseId, new PresetSources(rubricId, null));
    when(memberships.membership(courseId, actor.delegatedUserId(), actor))
        .thenReturn(new Membership("STUDENT", "ACTIVE"));
    assertThatThrownBy(() -> service.publish(courseCommand, actor, key))
        .isInstanceOf(EvaluationPresetService.CourseVisibilityException.class);
    verify(presets, never()).findPublishedModularRubric(any());
  }

  @Test
  void publishWithoutGoldenSetKeepsItNullAndDefaultsAMissingPrompt() throws Exception {
    when(presets.findPublishedModularRubric(rubricId)).thenReturn(Optional.of(rubricSource(null)));
    givenTeacher();

    PresetDetail created = service.publish(command(null), actor, key);

    assertThat(created.goldenSetSnapshot()).isNull();
    assertThat(created.suggestedUserPrompt()).isEmpty();
    assertThat(created.rubricSnapshot().path("userPrompt").asText()).isEmpty();
    verify(presets, never()).findPublishedGoldenSet(any());
    ArgumentCaptor<String> details = ArgumentCaptor.forClass(String.class);
    verify(audit).record(eq("PUBLISH"), any(), any(), any(), details.capture());
    assertThat(mapper.readTree(details.getValue()).path("sourceGoldenSetVersionId").isNull()).isTrue();
  }

  @Test
  void cloneReplaysTheStoredResponseForARepeatedKey() {
    UUID presetId = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    var stored = new ClonedRubric(UUID.randomUUID(), UUID.randomUUID(), 1, "P", "DRAFT", 1, "MODULAR_CUSTOM", "", List.of());
    when(memberships.membership(course, actor.delegatedUserId(), actor))
        .thenReturn(new Membership("TEACHER", "ACTIVE"));
    when(presets.findByIdAndVisible(presetId, actor.delegatedUserId(), List.of(course)))
        .thenReturn(Optional.of(preset(null)));
    when(idempotency.replay(eq("evaluation_preset.clone"), eq(actor), eq(key), anyString()))
        .thenReturn(Optional.of(mapper.valueToTree(stored)));

    assertThat(service.clonePresetToCourse(presetId, course, actor, key)).isEqualTo(stored);
    verify(presets, never()).createModularRubricDraft(any(), any(), any(), any());
    verifyNoInteractions(audit);
  }

  @Test
  void cloneReplayStillRequiresVisiblePresetAndActiveTargetMembership() {
    UUID presetId = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    when(memberships.membership(course, actor.delegatedUserId(), actor))
        .thenReturn(new Membership("STUDENT", "ACTIVE"));
    when(idempotency.replay(eq("evaluation_preset.clone"), eq(actor), eq(key), anyString()))
        .thenReturn(Optional.of(mapper.createObjectNode()));

    assertThatThrownBy(() -> service.clonePresetToCourse(presetId, course, actor, key))
        .isInstanceOf(EvaluationPresetService.CourseVisibilityException.class);
    verifyNoInteractions(idempotency, audit);
  }

  @Test
  void cloneOfAnInvisiblePresetIs404AndCreatesNothing() {
    UUID presetId = UUID.randomUUID();
    UUID targetCourse = UUID.randomUUID();
    when(memberships.membership(targetCourse, actor.delegatedUserId(), actor))
        .thenReturn(new Membership("TEACHER", "ACTIVE"));
    when(presets.findByIdAndVisible(presetId, actor.delegatedUserId(), List.of(targetCourse)))
        .thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.clonePresetToCourse(presetId, targetCourse, actor, key))
        .isInstanceOf(ResourceNotFoundException.class);
    verify(presets, never()).createModularRubricDraft(any(), any(), any(), any());
  }

  @Test
  void cloningCoursePresetRequiresItToBelongToTheAuthorizedTargetCourse() {
    UUID presetId = UUID.randomUUID();
    UUID targetCourse = UUID.randomUUID();
    when(memberships.membership(targetCourse, actor.delegatedUserId(), actor))
        .thenReturn(new Membership("TEACHER", "ACTIVE"));
    when(presets.findByIdAndVisible(presetId, actor.delegatedUserId(), List.of(targetCourse)))
        .thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.clonePresetToCourse(presetId, targetCourse, actor, key))
        .isInstanceOf(ResourceNotFoundException.class);
    verify(presets, never()).createModularRubricDraft(any(), any(), any(), any());
  }

  @Test
  void cloneCreatesAModularDraftWithTheDimensionsAndCopiesTheGoldenSet() {
    UUID course = UUID.randomUUID();
    PresetDetail preset = preset(goldenSetSnapshot());
    when(memberships.membership(course, actor.delegatedUserId(), actor))
        .thenReturn(new Membership("TEACHER", "ACTIVE"));
    when(presets.findByIdAndVisible(preset.id(), actor.delegatedUserId(), List.of(course)))
        .thenReturn(Optional.of(preset));
    var draft = new ClonedDraft(UUID.randomUUID(), UUID.randomUUID());
    when(presets.createModularRubricDraft(course, "Plantilla Java", "Guía", actor.delegatedUserId()))
        .thenReturn(draft);

    ClonedRubric result = service.clonePresetToCourse(preset.id(), course, actor, key);

    assertThat(result.id()).isEqualTo(draft.versionId());
    assertThat(result.familyId()).isEqualTo(draft.familyId());
    assertThat(result.state()).isEqualTo("DRAFT");
    assertThat(result.rubricKind()).isEqualTo("MODULAR_CUSTOM");
    assertThat(result.version()).isEqualTo(1);
    assertThat(result.userPrompt()).isEqualTo("Guía");
    assertThat(result.customDimensions()).singleElement().satisfies(dimension -> {
      assertThat(dimension.key()).isEqualTo("uso_ia");
      assertThat(dimension.weight()).isEqualByComparingTo(new BigDecimal("100"));
      assertThat(dimension.anchors().low().behavior()).isEqualTo("copia");
    });
    verify(presets).insertCustomDimensions(eq(draft.versionId()), any());
    verify(presets).createGoldenSetDraft(eq(course), eq("Plantilla Java"), any(), eq(actor.delegatedUserId()));
    verify(audit).record(eq("CLONE"), eq("evaluation_preset"), eq(preset.id()), eq(actor), anyString());
    verify(idempotency).complete(eq("evaluation_preset.clone"), eq(actor), eq(key), eq(draft.versionId()), any());
  }

  @Test
  void cloneWithoutGoldenSetOnlyCreatesTheRubric() {
    UUID course = UUID.randomUUID();
    PresetDetail preset = preset(null);
    when(memberships.membership(course, actor.delegatedUserId(), actor))
        .thenReturn(new Membership("TEACHER", "ACTIVE"));
    when(presets.findByIdAndVisible(preset.id(), actor.delegatedUserId(), List.of(course)))
        .thenReturn(Optional.of(preset));
    when(presets.createModularRubricDraft(any(), any(), any(), any()))
        .thenReturn(new ClonedDraft(UUID.randomUUID(), UUID.randomUUID()));

    service.clonePresetToCourse(preset.id(), course, actor, key);

    verify(presets, never()).createGoldenSetDraft(any(), any(), any(), any());
  }

  @Test
  void cloneFailsClearlyWhenAStoredSnapshotIsUnreadable() {
    PresetDetail broken =
        new PresetDetail(UUID.randomUUID(), "P", "D", actor.delegatedUserId(), "Ana", PresetVisibility.PUBLIC, null,
            mapper.createObjectNode().put("dimensions", "no-es-un-arreglo"), "", null, Instant.now());
    UUID targetCourse = UUID.randomUUID();
    when(memberships.membership(targetCourse, actor.delegatedUserId(), actor))
        .thenReturn(new Membership("TEACHER", "ACTIVE"));
    when(presets.findByIdAndVisible(broken.id(), actor.delegatedUserId(), List.of(targetCourse)))
        .thenReturn(Optional.of(broken));

    assertThatThrownBy(() -> service.clonePresetToCourse(broken.id(), targetCourse, actor, key))
        .isInstanceOf(IllegalStateException.class);
    verify(presets, never()).createModularRubricDraft(any(), any(), any(), any());
  }

  private void givenTeacher() {
    when(memberships.membership(sourceCourse, actor.delegatedUserId(), actor))
        .thenReturn(new Membership("TEACHER", "ACTIVE"));
  }

  private void givenTeacherWithRubric() {
    when(presets.findPublishedModularRubric(rubricId)).thenReturn(Optional.of(rubricSource("Guía")));
    givenTeacher();
  }

  private RubricSource rubricSource(String userPrompt) {
    return new RubricSource(sourceCourse, "Rúbrica origen", userPrompt, dimensions());
  }

  private PublishPresetCommand command(UUID goldenSet) {
    return new PublishPresetCommand(
        "  Plantilla Java ", " Descripción ", " Ana ", PresetVisibility.PUBLIC, null,
        new PresetSources(rubricId, goldenSet));
  }

  private JsonNode dimensions() {
    var anchors = mapper.createObjectNode();
    anchors.putObject("low").put("behavior", "copia").put("referenceScore", 10);
    anchors.putObject("medium").put("behavior", "adapta").put("referenceScore", 50);
    anchors.putObject("high").put("behavior", "razona").put("referenceScore", 90);
    var dimension = mapper.createObjectNode()
        .put("key", "uso_ia")
        .put("label", "Uso de IA")
        .put("criterion", "Usa la IA para aprender")
        .put("weight", 100)
        .put("displayOrder", 0);
    dimension.set("anchors", anchors);
    return mapper.createArrayNode().add(dimension);
  }

  private JsonNode goldenSetSnapshot() {
    var snapshot = mapper.createObjectNode();
    var item = snapshot.putArray("cases").addObject();
    item.putArray("transcript").addObject().put("role", "STUDENT").put("content", "hola");
    item.putObject("challengeContext").put("statement", "x");
    item.putObject("referenceScores").put("AUTONOMY", 80);
    item.put("reviewState", "REVIEWED");
    return snapshot;
  }

  private PresetDetail preset(JsonNode goldenSet) {
    var rubric = mapper.createObjectNode().put("kind", "MODULAR_CUSTOM").put("name", "R").put("userPrompt", "Guía");
    rubric.set("dimensions", dimensions());
    return new PresetDetail(
        UUID.randomUUID(), "Plantilla Java", "Descripción", actor.delegatedUserId(), "Ana",
        PresetVisibility.PUBLIC, null, rubric, "Guía", goldenSet, Instant.parse("2026-09-27T10:00:00Z"));
  }
}
