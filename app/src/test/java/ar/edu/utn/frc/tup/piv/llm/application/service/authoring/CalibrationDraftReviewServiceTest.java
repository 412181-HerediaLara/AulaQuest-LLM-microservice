package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationDraftRevisionConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService.PackVersion;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchors;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftProgress;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftScope;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftTimestamps;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.TargetType;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraftState;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail.CaseItem;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Edición del borrador: lo que valida, lo que guarda y los conflictos. */
class CalibrationDraftReviewServiceTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID DRAFT = UUID.randomUUID();
  private static final UUID RUBRIC = UUID.randomUUID();
  private static final UUID GOLDEN = UUID.randomUUID();
  private static final UUID CASE = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), "req-1", null, true);

  private final CalibrationDraftService calibrations = mock(CalibrationDraftService.class);
  private final CourseRubricPackService packs = mock(CourseRubricPackService.class);
  private final CourseGoldenSetService goldenSets = mock(CourseGoldenSetService.class);
  private final CalibrationDraftReviewService service =
      new CalibrationDraftReviewService(calibrations, packs, goldenSets);

  private static CalibrationDraftReviewService.DraftRef ref(long revision) {
    return new CalibrationDraftReviewService.DraftRef(COURSE, DRAFT, revision);
  }

  private static CalibrationDraft draft(CalibrationDraftState state, long revision) {
    Instant now = Instant.now();
    return new CalibrationDraft(new DraftIdentity(DRAFT, new DraftScope(COURSE, null), TargetType.COURSE, UUID.randomUUID()),
        new DraftProgress(revision, state, "{}"),
        new DraftTimestamps(now, now, state == CalibrationDraftState.CONSUMED ? now : null));
  }

  private static Anchors anchors() {
    return new Anchors(new Anchor("Bajo", 25, "Ej bajo"), new Anchor("Medio", 60, "Ej medio"),
        new Anchor("Alto", 90, "Ej alto"));
  }

  private static PackVersion pack(String state) {
    return new PackVersion(RUBRIC, UUID.randomUUID(), 1, "Rúbrica", state, 3, List.of(
        new DimensionCustomInput("autonomia", "Autonomía", "Pide ayuda", anchors(), new BigDecimal("60")),
        new DimensionCustomInput("claridad", "Claridad", "Explica", anchors(), new BigDecimal("40"))));
  }

  private static JsonNode node(String json) {
    try {
      return JSON.readTree(json.replace('\'', '"'));
    } catch (java.io.IOException e) {
      throw new IllegalStateException(e);
    }
  }

  private static final String LEVELS = "'levels':{'low':{'behavior':'a','example':'b','reference_score':25},"
      + "'medium':{'behavior':'a','example':'b','reference_score':60},"
      + "'high':{'behavior':'a','example':'b','reference_score':90}}";

  private static JsonNode dimensions(int first, int second) {
    return node("[{'key':'autonomia','name':'Autonomía nueva','description':'Línea uno\\nLínea dos','weight':" + first
        + "," + LEVELS + "},{'key':'claridad','name':'Claridad','description':'Explica','weight':" + second + ","
        + LEVELS + "}]");
  }

  private void stubDraft(CalibrationDraftState state, long revision, String rubricState) {
    when(calibrations.get(COURSE, DRAFT, ACTOR)).thenReturn(draft(state, revision));
    when(calibrations.getResourceSelection(DRAFT, ACTOR))
        .thenReturn(new ResourceSelection(RUBRIC, GOLDEN, null, List.of()));
    when(packs.get(COURSE, RUBRIC)).thenReturn(pack(rubricState));
    when(calibrations.update(eq(DRAFT), anyLong(), any(), any(), eq(ACTOR))).thenReturn(draft(state, revision + 1));
  }

  @Test
  void savingTheRubricUpdatesThePackAndAdvancesTheDraftRevision() {
    stubDraft(CalibrationDraftState.DRAFT, 4, "DRAFT");

    var saved = service.saveRubric(ref(4), dimensions(70, 30), ACTOR);

    assertThat(saved.revision()).isEqualTo(5);
    ArgumentCaptor<CourseRubricPackService.PackInput> input = ArgumentCaptor.forClass(CourseRubricPackService.PackInput.class);
    verify(packs).update(eq(COURSE), eq(RUBRIC), eq(3L), input.capture(), eq(ACTOR));
    assertThat(input.getValue().dimensions().get(0).label()).isEqualTo("Autonomía nueva");
    assertThat(input.getValue().dimensions().get(0).criterion()).isEqualTo("Línea uno\nLínea dos");
    assertThat(input.getValue().dimensions().get(0).weight()).isEqualByComparingTo("70");
    verify(calibrations).update(DRAFT, 4, "{}", null, ACTOR);
  }

  /** Rúbrica de tres criterios, para probar el reparto del resto del redondeo. */
  private static PackVersion threeCriteriaPack() {
    return new PackVersion(RUBRIC, UUID.randomUUID(), 1, "Rúbrica", "DRAFT", 3, List.of(
        new DimensionCustomInput("autonomia", "Autonomía", "Pide ayuda", anchors(), new BigDecimal("60")),
        new DimensionCustomInput("claridad", "Claridad", "Explica", anchors(), new BigDecimal("20")),
        new DimensionCustomInput("ritmo", "Ritmo", "Avanza", anchors(), new BigDecimal("20"))));
  }

  private static JsonNode threeDimensions(String first, String second, String third) {
    return node("[{'key':'autonomia','name':'Autonomía','description':'Pide ayuda','weight':" + first + "," + LEVELS
        + "},{'key':'claridad','name':'Claridad','description':'Explica','weight':" + second + "," + LEVELS
        + "},{'key':'ritmo','name':'Ritmo','description':'Avanza','weight':" + third + "," + LEVELS + "}]");
  }

  /** Los pesos que no suman 100 se normalizan igual que en la importación y se guardan así. */
  @Test
  void weightsThatDoNotAddUpTo100AreNormalizedAndTheSavedRubricSumsExactly100() {
    stubDraft(CalibrationDraftState.DRAFT, 4, "DRAFT");

    var saved = service.saveRubric(ref(4), dimensions(70, 40), ACTOR);

    ArgumentCaptor<CourseRubricPackService.PackInput> input = ArgumentCaptor.forClass(CourseRubricPackService.PackInput.class);
    verify(packs).update(eq(COURSE), eq(RUBRIC), eq(3L), input.capture(), eq(ACTOR));
    assertThat(input.getValue().dimensions().get(0).weight()).isEqualByComparingTo("63.64");
    assertThat(input.getValue().dimensions().get(1).weight()).isEqualByComparingTo("36.36");
    assertThat(saved.warnings()).anySatisfy(w -> {
      assertThat(w.path()).isEqualTo("/dimensions");
      assertThat(w.code()).isEqualTo("WEIGHTS_NORMALIZED");
      assertThat(w.message()).isEqualTo("Los pesos se ajustaron para sumar 100");
    });
  }

  @Test
  void aSplitThatIsExactlyCorrectSavesWithoutAWarning() {
    stubDraft(CalibrationDraftState.DRAFT, 4, "DRAFT");

    var saved = service.saveRubric(ref(4), dimensions(70, 30), ACTOR);

    assertThat(saved.warnings()).isEmpty();
  }

  @Test
  void onePointTwoPointTwoSplitsTo25And25And50() {
    stubDraft(CalibrationDraftState.DRAFT, 4, "DRAFT");
    when(packs.get(COURSE, RUBRIC)).thenReturn(threeCriteriaPack());

    service.saveRubric(ref(4), threeDimensions("1", "1", "2"), ACTOR);

    ArgumentCaptor<CourseRubricPackService.PackInput> input = ArgumentCaptor.forClass(CourseRubricPackService.PackInput.class);
    verify(packs).update(eq(COURSE), eq(RUBRIC), eq(3L), input.capture(), eq(ACTOR));
    assertThat(input.getValue().dimensions().stream().map(d -> d.weight().toPlainString()).toList())
        .containsExactly("25.00", "25.00", "50.00");
  }

  @Test
  void thirtyThirtyThirtyPutsTheRoundingRemainderOnTheLastCriterion() {
    stubDraft(CalibrationDraftState.DRAFT, 4, "DRAFT");
    when(packs.get(COURSE, RUBRIC)).thenReturn(threeCriteriaPack());

    service.saveRubric(ref(4), threeDimensions("30", "30", "30"), ACTOR);

    ArgumentCaptor<CourseRubricPackService.PackInput> input = ArgumentCaptor.forClass(CourseRubricPackService.PackInput.class);
    verify(packs).update(eq(COURSE), eq(RUBRIC), eq(3L), input.capture(), eq(ACTOR));
    assertThat(input.getValue().dimensions().stream().map(d -> d.weight().toPlainString()).toList())
        .containsExactly("33.33", "33.33", "33.34");
  }

  @Test
  void aZeroOrNegativeWeightIsRejectedAtItsField() {
    stubDraft(CalibrationDraftState.DRAFT, 4, "DRAFT");

    assertThatThrownBy(() -> service.saveRubric(ref(4), dimensions(0, 40), ACTOR))
        .isInstanceOfSatisfying(InvalidRubricBundleException.class, e -> assertThat(e.violations())
            .anySatisfy(v -> {
              assertThat(v.path()).isEqualTo("/dimensions/0/weight");
              assertThat(v.code()).isEqualTo("OUT_OF_RANGE");
            }));
    assertThatThrownBy(() -> service.saveRubric(ref(4), dimensions(-5, 40), ACTOR))
        .isInstanceOf(InvalidRubricBundleException.class);
    verify(packs, never()).update(any(), any(), anyLong(), any(), any());
  }

  @Test
  void aMissingOrNonNumericWeightIsStillAnErrorAndNothingIsNormalized() {
    stubDraft(CalibrationDraftState.DRAFT, 4, "DRAFT");

    assertThatThrownBy(() -> service.saveRubric(ref(4), node("[{'key':'autonomia','name':'A','description':'d',"
        + "'weight':'treinta'," + LEVELS + "},{'key':'claridad','name':'C','description':'d','weight':40," + LEVELS
        + "}]"), ACTOR))
        .isInstanceOfSatisfying(InvalidRubricBundleException.class, e -> assertThat(e.violations())
            .anySatisfy(v -> assertThat(v.path()).isEqualTo("/dimensions/0/weight")));
    verify(packs, never()).update(any(), any(), anyLong(), any(), any());
  }

  @Test
  void changingTheKeysIsRejectedAndATooLongTextPointsAtItsField() {
    stubDraft(CalibrationDraftState.DRAFT, 4, "DRAFT");
    JsonNode renamed = dimensions(60, 40);
    ((com.fasterxml.jackson.databind.node.ObjectNode) renamed.get(0)).put("key", "otra");
    ((com.fasterxml.jackson.databind.node.ObjectNode) renamed.get(1)).put("description", "x".repeat(1001));

    assertThatThrownBy(() -> service.saveRubric(ref(4), renamed, ACTOR))
        .isInstanceOfSatisfying(InvalidRubricBundleException.class, e -> assertThat(e.violations())
            .extracting(v -> v.code() + "@" + v.path())
            .contains("KEYS_CHANGED@/dimensions", "TOO_LONG@/dimensions/1/description"));
  }

  @Test
  void aMissingDimensionsListIsRejected() {
    stubDraft(CalibrationDraftState.DRAFT, 4, "DRAFT");

    assertThatThrownBy(() -> service.saveRubric(ref(4), null, ACTOR))
        .isInstanceOf(InvalidRubricBundleException.class);
  }

  @Test
  void aPublishedRubricAndAConsumedDraftAreConflicts() {
    stubDraft(CalibrationDraftState.DRAFT, 4, "PUBLISHED");
    assertThatThrownBy(() -> service.saveRubric(ref(4), dimensions(60, 40), ACTOR))
        .isInstanceOf(CodedException.class);

    stubDraft(CalibrationDraftState.CONSUMED, 4, "DRAFT");
    assertThatThrownBy(() -> service.saveRubric(ref(4), dimensions(60, 40), ACTOR))
        .isInstanceOf(CodedException.class);
    verify(packs, never()).update(any(), any(), anyLong(), any(), any());
  }

  @Test
  void aStaleRevisionIsAConflict() {
    stubDraft(CalibrationDraftState.DRAFT, 5, "DRAFT");

    assertThatThrownBy(() -> service.saveRubric(ref(4), dimensions(60, 40), ACTOR))
        .isInstanceOf(CalibrationDraftRevisionConflictException.class);
  }

  private void stubCase(String sources) {
    stubDraft(CalibrationDraftState.DRAFT, 2, "DRAFT");
    CaseItem item = new CaseItem(CASE, 1,
        node("[{'role':'STUDENT','content':'hola'},{'role':'TUTOR','content':'pensemos'}]"),
        node("{'autonomia':20,'claridad':30}"), node("'Enunciado'"), node("{'level_hint':'LOW','origin':'X'}"), null,
        "DRAFT", node("{'autonomia':'ok','claridad':'ok'}"), sources == null ? null : node(sources), node("{'autonomia':40}"),
        null);
    when(goldenSets.get(COURSE, GOLDEN)).thenReturn(new GoldenSetDetail(GOLDEN, UUID.randomUUID(), "g", 1, "DRAFT",
        null, List.of(item)));
  }

  private static JsonNode caseContent(int claridad) {
    return node("{'transcript':[{'role':'STUDENT','content':'hola'},{'role':'TUTOR','content':'pensemos\\ncon calma'}],"
        + "'reference_scores':{'autonomia':20,'claridad':" + claridad + "},"
        + "'score_justifications':{'autonomia':'ok','claridad':'mejor'}}");
  }

  @Test
  void savingACaseKeepsTheSourceOfUntouchedScoresAndMarksTheChangedOneAsTeachers() {
    stubCase("{'autonomia':'MODEL_ACCEPTED','claridad':'TARGET'}");

    var saved = service.saveCase(ref(2), CASE, caseContent(55), ACTOR);

    assertThat(saved.revision()).isEqualTo(3);
    ArgumentCaptor<GoldenSetCaseInput> input = ArgumentCaptor.forClass(GoldenSetCaseInput.class);
    verify(goldenSets).updateCase(eq(COURSE), eq(GOLDEN), eq(CASE), input.capture(), eq(ACTOR));
    GoldenSetCaseInput value = input.getValue();
    assertThat(value.scoreSources().path("autonomia").asText()).isEqualTo("MODEL_ACCEPTED");
    assertThat(value.scoreSources().path("claridad").asText()).isEqualTo("TEACHER");
    assertThat(value.referenceScores().path("claridad").asInt()).isEqualTo(55);
    assertThat(value.transcript().get(1).path("content").asText()).isEqualTo("pensemos\ncon calma");
    assertThat(value.rehearsalScores().path("autonomia").asInt()).isEqualTo(40);
    assertThat(value.metadata().path("level_hint").asText()).isEqualTo("LOW");
  }

  @Test
  void aCaseWithoutRecordedSourcesTakesTheTeachersAndAnInvalidOneIsRejectedByField() {
    stubCase(null);
    service.saveCase(ref(2), CASE, caseContent(30), ACTOR);

    JsonNode broken = node("{'transcript':[{'role':'STUDENT','content':'solo'}],'reference_scores':{'autonomia':20,"
        + "'claridad':101},'score_justifications':{}}");
    assertThatThrownBy(() -> service.saveCase(ref(2), CASE, broken, ACTOR))
        .isInstanceOfSatisfying(InvalidRubricBundleException.class, e -> assertThat(e.violations())
            .extracting(v -> v.path())
            .contains("/transcript", "/reference_scores/claridad"));
  }

  @Test
  void aCaseThatIsNotInTheDraftIsNotFoundAndAMissingBodyIsInvalid() {
    stubCase(null);

    assertThatThrownBy(() -> service.saveCase(ref(2), UUID.randomUUID(), caseContent(30), ACTOR))
        .isInstanceOf(ResourceNotFoundException.class);
    assertThatThrownBy(() -> service.saveCase(ref(2), CASE, null, ACTOR))
        .isInstanceOf(InvalidRubricBundleException.class);
  }
}
