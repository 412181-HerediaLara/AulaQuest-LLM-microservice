package ar.edu.utn.frc.tup.piv.llm.application.service.copilot;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStageRules;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchApplier;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchOp;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchFixtures;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Validación del borrador del copiloto con el validador del bundle v2. */
class CopilotBundleCheckTest {

  @Test
  void completeDraftPassesTheBundleValidator() {
    var result = CopilotBundleCheck.check(CopilotPatchFixtures.completeDraft());

    assertThat(result.valid()).isTrue();
    assertThat(result.errors()).isEmpty();
  }

  @Test
  void draftBuiltOnlyWithTheApplierPassesTheBundleValidator() {
    ObjectNode draft = CopilotPatchFixtures.casesWithoutNotes();
    var dimensions = CopilotPatchApplier.apply(draft, CopilotDraftMeta.empty(), List.of(
        new CopilotPatchOp.UpsertDimension("claridad", "Claridad", BigDecimal.valueOf(40), "Explica el problema"),
        new CopilotPatchOp.UpsertDimension("autonomia", "Autonomía", BigDecimal.valueOf(60), "Intenta antes"),
        levels("claridad"), levels("autonomia")),
        new CopilotPatchApplier.Turn(CopilotPatchAuthor.COPILOT, null, 1));
    assertThat(dimensions.valid()).isTrue();

    List<CopilotPatchOp> notes = new ArrayList<>();
    for (int c = 0; c < 3; c++) {
      notes.add(new CopilotPatchOp.SetCaseNote(c, "claridad", 30 + c * 20));
      notes.add(new CopilotPatchOp.SetCaseNote(c, "autonomia", 70 - c * 20));
    }
    var withNotes = CopilotPatchApplier.apply(dimensions.bundleDraft(), dimensions.draftMeta(), notes,
        new CopilotPatchApplier.Turn(CopilotPatchAuthor.TEACHER, null, 2));
    assertThat(withNotes.valid()).isTrue();

    var result = CopilotBundleCheck.check(withNotes.bundleDraft());

    assertThat(result.errors()).isEmpty();
    assertThat(result.valid()).isTrue();
  }

  @Test
  void skillMarkdownOf4000CharactersAppliesAndTheCompleteDraftPassesTheBundleValidator() {
    var applied = CopilotPatchApplier.apply(CopilotPatchFixtures.completeDraft(), CopilotDraftMeta.empty(), List.of(
        new CopilotPatchOp.AttachSkillMarkdown("Pauta de mensajes", "m".repeat(4000))),
        new CopilotPatchApplier.Turn(CopilotPatchAuthor.COPILOT, null, 1));

    assertThat(applied.valid()).isTrue();
    assertThat(CopilotBundleCheck.check(applied.bundleDraft()).errors()).isEmpty();
    assertThat(CopilotBundleCheck.check(applied.bundleDraft()).valid()).isTrue();
  }

  @Test
  void partialDraftWithoutCasesIsReportedWithItsPath() {
    ObjectNode partial = CopilotPatchFixtures.completeDraft();
    partial.remove("golden_cases");

    var result = CopilotBundleCheck.check(partial);

    assertThat(result.valid()).isFalse();
    assertThat(result.errors()).anyMatch(v -> v.path().contains("golden_cases"));
  }

  @Test
  void caseMissingADimensionNoteIsReported() {
    ObjectNode draft = CopilotPatchFixtures.completeDraft();
    ((ObjectNode) draft.get("golden_cases").get(0).get("reference_scores")).remove("autonomia");

    var result = CopilotBundleCheck.check(draft);

    assertThat(result.valid()).isFalse();
    assertThat(result.errors()).isNotEmpty();
  }

  @Test
  void zeroWeightsAreFlaggedByTheBundleValidatorEvenThoughTheParserAdmitsThem() {
    ObjectNode draft = CopilotPatchFixtures.completeDraft();
    ((ObjectNode) draft.get("dimensions").get(0)).put("weight", 0);

    var result = CopilotBundleCheck.check(draft);

    assertThat(result.valid()).isFalse();
  }

  @Test
  void aDraftWithoutLevelsFailsTheValidatorAndTheChecklistOfCriteriaStopsItToo() {
    // Desde el camino 1 el validador v2 exige los tres niveles de cada dimensión (REQUIRED en levels).
    var draft = CopilotPatchApplier.apply(CopilotPatchFixtures.casesWithoutNotes(), CopilotDraftMeta.empty(), List.of(
        new CopilotPatchOp.UpsertDimension("claridad", "Claridad", BigDecimal.valueOf(40), "Explica el problema"),
        new CopilotPatchOp.UpsertDimension("autonomia", "Autonomía", BigDecimal.valueOf(60), "Intenta antes")),
        new CopilotPatchApplier.Turn(CopilotPatchAuthor.COPILOT, null, 1));
    assertThat(draft.valid()).isTrue();
    List<CopilotPatchOp> notes = new ArrayList<>();
    for (int c = 0; c < 3; c++) {
      notes.add(new CopilotPatchOp.SetCaseNote(c, "claridad", 30 + c * 20));
      notes.add(new CopilotPatchOp.SetCaseNote(c, "autonomia", 70 - c * 20));
    }
    draft = CopilotPatchApplier.apply(draft.bundleDraft(), draft.draftMeta(), notes,
        new CopilotPatchApplier.Turn(CopilotPatchAuthor.TEACHER, null, 2));
    assertThat(draft.valid()).isTrue();

    var validation = CopilotBundleCheck.check(draft.bundleDraft());
    var checklist = CopilotStageRules.evaluate(draft.bundleDraft(), draft.draftMeta(), validation.valid());

    assertThat(validation.valid()).isFalse();
    assertThat(validation.errors()).extracting(BundleViolation::path)
        .containsExactly("/dimensions/0/levels", "/dimensions/1/levels");
    assertThat(checklist.stream().filter(c -> c.stage() == CopilotStage.CRITERIA).findFirst().orElseThrow()
        .complete()).isFalse();
  }

  @Test
  void aDimensionWithOnlySomeLevelsFailsTheValidatorAndTheChecklistCatchesItToo() {
    // Con un solo nivel guardado el objeto levels no cumple el esquema (exige low, medium y high).
    var draft = CopilotPatchFixtures.completeDraft();
    ((ObjectNode) draft.get("dimensions").get(0).get("levels")).remove("high");

    var validation = CopilotBundleCheck.check(draft);

    assertThat(validation.valid()).isFalse();
    assertThat(validation.errors()).isNotEmpty();
  }

  @Test
  void levelsSetByTheApplierWithAllThreeLevelsPassTheValidator() {
    var applied = CopilotPatchApplier.apply(CopilotPatchFixtures.completeDraft(), CopilotDraftMeta.empty(), List.of(
        new CopilotPatchOp.SetLevels("claridad",
            new CopilotPatchOp.LevelText("Explica con sus palabras", "Dice qué no entiende"),
            new CopilotPatchOp.LevelText("Pregunta lo justo", "¿Qué parte te cuesta?"),
            new CopilotPatchOp.LevelText("Corrige su duda", "Ya lo probé así"))),
        new CopilotPatchApplier.Turn(CopilotPatchAuthor.COPILOT, null, 1));

    assertThat(applied.valid()).isTrue();
    assertThat(CopilotBundleCheck.check(applied.bundleDraft()).valid()).isTrue();
  }

  private static CopilotPatchOp levels(String key) {
    return new CopilotPatchOp.SetLevels(key, new CopilotPatchOp.LevelText("Conducta baja", "Ejemplo bajo"),
        new CopilotPatchOp.LevelText("Conducta media", "Ejemplo medio"),
        new CopilotPatchOp.LevelText("Conducta alta", "Ejemplo alto"));
  }
}
