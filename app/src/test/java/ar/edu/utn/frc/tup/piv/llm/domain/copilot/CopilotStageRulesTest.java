package ar.edu.utn.frc.tup.piv.llm.domain.copilot;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.copilot.StageChecklist.Code;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.StageChecklist.Item;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.CaseStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.Edit;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.RehearsalState;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.SkillsDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchApplier;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchOp;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotSkillRules;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Checklist de cada etapa, transiciones y reinicio por cambio de alcance (diseño K1 §5, contrato v1). */
class CopilotStageRulesTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final List<String> KEYS = List.of("claridad", "autonomia");
  private static final List<Integer> WEIGHTS = List.of(40, 60);

  // ---------- Checklist: cada código cumplido y no cumplido ----------

  @Test
  void pendingProposalsBlockTheirStageWithoutChangingOtherStages() {
    var base = evaluate(draft(KEYS, WEIGHTS, 3), completeMeta(3), true);
    var meta = MAPPER.createObjectNode();
    meta.putArray("pending_proposals").addObject().put("stage", "FOCUS").put("status", "PENDING");
    var checklist = CopilotStageRules.withPending(base, meta);
    assertThat(done(checklist, CopilotStage.FOCUS, Code.PROPOSAL_PENDING)).isFalse();
    assertThat(CopilotStageRules.checkMove(CopilotStage.FOCUS, CopilotStage.CRITERIA, checklist).code())
        .isEqualTo(CopilotStageRules.STAGE_INCOMPLETE);
    assertThat(checklist.get(2)).isEqualTo(base.get(2));
  }

  // Cruce: una propuesta pendiente de CRITERIA sigue bloqueando la etapa aunque el ensayo del equipo
  // haya escrito su detalle en el draft_meta (ver CopilotDraftMetaCrossTest).
  @Test
  void aProposalPendingInCriteriaBlocksTheMoveToSkills() {
    var base = evaluate(draft(KEYS, WEIGHTS, 3), completeMeta(3), true);
    var meta = MAPPER.createObjectNode();
    meta.putArray("pending_proposals").addObject().put("stage", "CRITERIA").put("status", "PENDING");
    var checklist = CopilotStageRules.withPending(base, meta);
    assertThat(done(checklist, CopilotStage.CRITERIA, Code.PROPOSAL_PENDING)).isFalse();
    assertThat(CopilotStageRules.checkMove(CopilotStage.CRITERIA, CopilotStage.SKILLS, checklist).code())
        .isEqualTo(CopilotStageRules.STAGE_INCOMPLETE);
  }

  @Test
  void aCompleteDraftCompletesEveryCheckedStageInOrder() {
    var checklist = evaluate(draft(KEYS, WEIGHTS, 3), completeMeta(3), true);

    assertThat(checklist).extracting(StageChecklist::stage)
        .containsExactlyElementsOf(CopilotStageRules.CHECKED_STAGES);
    assertThat(checklist).allSatisfy(stage -> assertThat(stage.complete()).isTrue());
  }

  @Test
  void theChecklistUsesTheClosedCodesOfTheContractInStageOrder() {
    var codes = evaluate(draft(KEYS, WEIGHTS, 3), completeMeta(3), true).stream()
        .flatMap(stage -> stage.items().stream())
        .map(Item::code)
        .toList();

    assertThat(codes).containsExactly(Code.SCOPE_SET, Code.DIMENSIONS_COUNT, Code.WEIGHTS_SUM_100,
        Code.CRITERIA_ALL, Code.LEVELS_ALL, Code.SKILLS_DECIDED, Code.CASES_COUNT, Code.CASE_NOTES_CONFIRMED,
        Code.LEVELS_INCOMPLETE, Code.REHEARSAL_DONE, Code.SUMMARY_APPROVED);
  }

  @Test
  void scopeSetNeedsAKindAndAChallengeIdForChallenges() {
    ObjectNode withoutKind = draft(KEYS, WEIGHTS, 3);
    withoutKind.remove("kind");
    assertThat(done(evaluate(withoutKind, completeMeta(3), true), CopilotStage.SCOPE, Code.SCOPE_SET)).isFalse();

    ObjectNode challenge = draft(KEYS, WEIGHTS, 3);
    challenge.put("kind", "CHALLENGE");
    challenge.putNull("challenge_id");
    assertThat(done(evaluate(challenge, completeMeta(3), true), CopilotStage.SCOPE, Code.SCOPE_SET)).isFalse();

    challenge.put("challenge_id", UUID.randomUUID().toString());
    assertThat(done(evaluate(challenge, completeMeta(3), true), CopilotStage.SCOPE, Code.SCOPE_SET)).isTrue();
  }

  @Test
  void dimensionsCountAcceptsOneToFiveWithKeyNameAndWeight() {
    var none = evaluate(draft(List.of(), List.of(), 3), completeMeta(3), true);
    assertThat(item(none, CopilotStage.FOCUS, Code.DIMENSIONS_COUNT).done()).isFalse();
    assertThat(item(none, CopilotStage.FOCUS, Code.DIMENSIONS_COUNT).detail()).containsEntry("count", 0);

    var one = evaluate(draft(List.of("claridad"), List.of(100), 3), completeMeta(3), true);
    assertThat(item(one, CopilotStage.FOCUS, Code.DIMENSIONS_COUNT).done()).isTrue();
    assertThat(item(one, CopilotStage.FOCUS, Code.DIMENSIONS_COUNT).detail()).containsEntry("count", 1);

    var five = evaluate(draft(keys(5), List.of(20, 20, 20, 20, 20), 3), completeMeta(3), true);
    assertThat(item(five, CopilotStage.FOCUS, Code.DIMENSIONS_COUNT).done()).isTrue();

    var six = evaluate(draft(keys(6), List.of(16, 16, 17, 17, 17, 17), 3), completeMeta(3), true);
    assertThat(item(six, CopilotStage.FOCUS, Code.DIMENSIONS_COUNT).done()).isFalse();
    assertThat(item(six, CopilotStage.FOCUS, Code.DIMENSIONS_COUNT).detail()).containsEntry("count", 6);
  }

  @Test
  void aDimensionWithoutNameOrKeyOrWeightBreaksDimensionsCount() {
    ObjectNode noName = draft(KEYS, WEIGHTS, 3);
    ((ObjectNode) noName.get("dimensions").get(0)).remove("name");
    assertThat(done(evaluate(noName, completeMeta(3), true), CopilotStage.FOCUS, Code.DIMENSIONS_COUNT)).isFalse();

    ObjectNode noWeight = draft(KEYS, WEIGHTS, 3);
    ((ObjectNode) noWeight.get("dimensions").get(1)).remove("weight");
    assertThat(done(evaluate(noWeight, completeMeta(3), true), CopilotStage.FOCUS, Code.DIMENSIONS_COUNT)).isFalse();
  }

  @Test
  void weightsDoNotHaveToSumOneHundredButMustBePositiveAndDetailTheSum() {
    var ninetyFive = evaluate(draft(KEYS, List.of(40, 55), 3), completeMeta(3), true);
    Item short95 = item(ninetyFive, CopilotStage.FOCUS, Code.WEIGHTS_SUM_100);
    assertThat(short95.done()).isTrue();
    assertThat((BigDecimal) short95.detail().get("sum")).isEqualByComparingTo("95");

    var equalWeights = evaluate(draft(KEYS, List.of(1, 1), 3), completeMeta(3), true);
    assertThat(done(equalWeights, CopilotStage.FOCUS, Code.WEIGHTS_SUM_100)).isTrue();

    var hundred = evaluate(draft(KEYS, WEIGHTS, 3), completeMeta(3), true);
    Item exact = item(hundred, CopilotStage.FOCUS, Code.WEIGHTS_SUM_100);
    assertThat(exact.done()).isTrue();
    assertThat((BigDecimal) exact.detail().get("sum")).isEqualByComparingTo("100");
  }

  @Test
  void aZeroWeightMakesTheWeightsItemIncomplete() {
    var zero = evaluate(draft(KEYS, List.of(0, 50), 3), completeMeta(3), true);
    assertThat(done(zero, CopilotStage.FOCUS, Code.WEIGHTS_SUM_100)).isFalse();
  }

  @Test
  void criteriaAllNeedsANonBlankDescriptionForEveryDimension() {
    ObjectNode blank = draft(KEYS, WEIGHTS, 3);
    ((ObjectNode) blank.get("dimensions").get(0)).put("description", "   ");
    assertThat(done(evaluate(blank, completeMeta(3), true), CopilotStage.CRITERIA, Code.CRITERIA_ALL)).isFalse();

    assertThat(done(evaluate(draft(List.of(), List.of(), 3), completeMeta(3), true),
        CopilotStage.CRITERIA, Code.CRITERIA_ALL)).isFalse();
    assertThat(done(evaluate(draft(KEYS, WEIGHTS, 3), completeMeta(3), true),
        CopilotStage.CRITERIA, Code.CRITERIA_ALL)).isTrue();
  }

  @Test
  void skillsAreDecidedWithSkipOrWithAtLeastOneSkillWhenUsed() {
    CopilotDraftMeta pending = withSkills(completeMeta(3), SkillsDecision.PENDING);
    assertThat(done(evaluate(draft(KEYS, WEIGHTS, 3), pending, true), CopilotStage.SKILLS, Code.SKILLS_DECIDED))
        .isFalse();

    CopilotDraftMeta skip = withSkills(completeMeta(3), SkillsDecision.SKIP);
    assertThat(done(evaluate(draft(KEYS, WEIGHTS, 3), skip, true), CopilotStage.SKILLS, Code.SKILLS_DECIDED))
        .isTrue();

    CopilotDraftMeta use = withSkills(completeMeta(3), SkillsDecision.USE);
    assertThat(done(evaluate(draft(KEYS, WEIGHTS, 3), use, true), CopilotStage.SKILLS, Code.SKILLS_DECIDED))
        .isFalse();

    ObjectNode withSkill = draft(KEYS, WEIGHTS, 3);
    withSkill.putArray("skills").addObject().put("key", "rubrica-clara");
    assertThat(done(evaluate(withSkill, use, true), CopilotStage.SKILLS, Code.SKILLS_DECIDED)).isTrue();
  }

  @Test
  void usingSkillsWithAnEmptyListLeavesTheStageIncompleteAndAChosenSkillCompletesIt() {
    CopilotDraftMeta use = withSkills(completeMeta(3), SkillsDecision.USE);
    ObjectNode emptied = draft(KEYS, WEIGHTS, 3);
    emptied.putArray("skills");
    assertThat(done(evaluate(emptied, use, true), CopilotStage.SKILLS, Code.SKILLS_DECIDED)).isFalse();

    for (SkillsDecision from : List.of(SkillsDecision.PENDING, SkillsDecision.SKIP, SkillsDecision.INHERIT)) {
      var applied = CopilotPatchApplier.apply(draft(KEYS, WEIGHTS, 3), withSkills(completeMeta(3), from),
          List.of(new CopilotPatchOp.SelectSkill("rubrica-clara")),
          new CopilotPatchApplier.Turn(CopilotPatchAuthor.COPILOT, null, 1, CopilotSkillRules.NONE));
      assertThat(applied.draftMeta().skillsDecision()).isEqualTo(SkillsDecision.USE);
      assertThat(done(evaluate(applied.bundleDraft(), applied.draftMeta(), true), CopilotStage.SKILLS,
          Code.SKILLS_DECIDED)).as("desde %s", from).isTrue();
    }

    var removed = CopilotPatchApplier.apply(draft(KEYS, WEIGHTS, 3), withSkills(completeMeta(3), SkillsDecision.PENDING),
        List.of(new CopilotPatchOp.SelectSkill("rubrica-clara"), new CopilotPatchOp.RemoveSkill("rubrica-clara", null)),
        new CopilotPatchApplier.Turn(CopilotPatchAuthor.COPILOT, null, 1, CopilotSkillRules.NONE));
    assertThat(removed.draftMeta().skillsDecision()).isEqualTo(SkillsDecision.USE);
    assertThat(done(evaluate(removed.bundleDraft(), removed.draftMeta(), true), CopilotStage.SKILLS,
        Code.SKILLS_DECIDED)).isFalse();
  }

  @Test
  void casesCountAcceptsThreeToFiveOnly() {
    assertThat(item(evaluate(draft(KEYS, WEIGHTS, 2), completeMeta(2), true), CopilotStage.CASES,
        Code.CASES_COUNT).done()).isFalse();
    assertThat(item(evaluate(draft(KEYS, WEIGHTS, 2), completeMeta(2), true), CopilotStage.CASES,
        Code.CASES_COUNT).detail()).containsEntry("count", 2);
    assertThat(done(evaluate(draft(KEYS, WEIGHTS, 3), completeMeta(3), true), CopilotStage.CASES,
        Code.CASES_COUNT)).isTrue();
    assertThat(done(evaluate(draft(KEYS, WEIGHTS, 5), completeMeta(5), true), CopilotStage.CASES,
        Code.CASES_COUNT)).isTrue();
    assertThat(done(evaluate(draft(KEYS, WEIGHTS, 6), completeMeta(6), true), CopilotStage.CASES,
        Code.CASES_COUNT)).isFalse();
  }

  @Test
  void casePolicyRequiresCoverageAndKeepsLegacyWarning() {
    ObjectNode old = draft(KEYS, WEIGHTS, 3);
    var legacy = CopilotStageRules.evaluate(old, completeMeta(3), true, false);
    assertThat(done(legacy, CopilotStage.CASES, Code.LEVELS_INCOMPLETE)).isTrue();
    assertThat(done(legacy, CopilotStage.CASES, Code.CASES_COUNT)).isTrue();
    assertThat(done(CopilotStageRules.evaluate(old, completeMeta(3), true, true),
        CopilotStage.CASES, Code.CASES_COUNT)).isFalse();
    ObjectNode six = draft(KEYS, WEIGHTS, 6);
    for (JsonNode dimension : six.path("dimensions")) {
      ObjectNode levels = (ObjectNode) dimension.path("levels");
      ((ObjectNode) levels.path("low")).put("reference_score", 25);
      ((ObjectNode) levels.path("medium")).put("reference_score", 60);
      ((ObjectNode) levels.path("high")).put("reference_score", 90);
    }
    for (int i = 0; i < 6; i++) {
      ObjectNode scores = (ObjectNode) six.path("golden_cases").get(i).path("reference_scores");
      int score = new int[] {25, 25, 60, 60, 90, 90}[i];
      KEYS.forEach(key -> scores.put(key, score));
    }
    assertThat(done(CopilotStageRules.evaluate(six, completeMeta(6), true, true),
        CopilotStage.CASES, Code.CASES_COUNT)).isTrue();
    ((ObjectNode) six.path("golden_cases").get(0).path("reference_scores"))
        .put(KEYS.getFirst(), 60);
    assertThat(done(CopilotStageRules.evaluate(six, completeMeta(6), true, true),
        CopilotStage.CASES, Code.CASES_COUNT)).isFalse();
  }

  @Test
  void caseNotesMustBeConfirmedForEveryCase() {
    CopilotDraftMeta oneToReview = new CopilotDraftMeta(
        List.of(confirmed(0), new CaseStatus(1, ReviewStatus.TO_REVIEW, RehearsalState.NONE, null), confirmed(2)),
        SkillsDecision.SKIP, false, false, List.of());
    assertThat(done(evaluate(draft(KEYS, WEIGHTS, 3), oneToReview, true), CopilotStage.CASES,
        Code.CASE_NOTES_CONFIRMED)).isFalse();

    assertThat(done(evaluate(draft(KEYS, WEIGHTS, 3), completeMeta(3), true), CopilotStage.CASES,
        Code.CASE_NOTES_CONFIRMED)).isTrue();
  }

  @Test
  void aDimensionAddedAfterTheNotesLeavesACaseWithoutNoteAndBreaksTheCheck() {
    ObjectNode draft = draft(KEYS, WEIGHTS, 3);
    ((ArrayNode) draft.get("dimensions")).add(dimension("precision", 0));

    var checklist = evaluate(draft, completeMeta(3), true);

    assertThat(done(checklist, CopilotStage.CASES, Code.CASE_NOTES_CONFIRMED)).isFalse();
    assertThat(checklist.stream().filter(stage -> stage.stage() == CopilotStage.CASES).findFirst().orElseThrow()
        .complete()).isFalse();
  }

  @Test
  void aStaleOrUntestedRehearsalDoesNotCompleteTheRehearsalStage() {
    assertThat(done(evaluate(draft(KEYS, WEIGHTS, 3), withRehearsal(RehearsalState.NONE), true),
        CopilotStage.REHEARSAL, Code.REHEARSAL_DONE)).isFalse();
    assertThat(done(evaluate(draft(KEYS, WEIGHTS, 3), withRehearsal(RehearsalState.STALE), true),
        CopilotStage.REHEARSAL, Code.REHEARSAL_DONE)).isFalse();
    assertThat(done(evaluate(draft(KEYS, WEIGHTS, 3), withRehearsal(RehearsalState.DONE), true),
        CopilotStage.REHEARSAL, Code.REHEARSAL_DONE)).isTrue();
    assertThat(done(evaluate(draft(KEYS, WEIGHTS, 3), withRehearsal(RehearsalState.SKIPPED), true),
        CopilotStage.REHEARSAL, Code.REHEARSAL_DONE)).isTrue();
  }

  @Test
  void summaryNeedsApprovalAndAValidBundle() {
    CopilotDraftMeta notApproved = new CopilotDraftMeta(completeMeta(3).caseStatus(), SkillsDecision.SKIP, false,
        false, List.of());
    assertThat(done(evaluate(draft(KEYS, WEIGHTS, 3), notApproved, true), CopilotStage.SUMMARY,
        Code.SUMMARY_APPROVED)).isFalse();

    var approvedButInvalid = evaluate(draft(KEYS, WEIGHTS, 3), completeMeta(3), false);
    assertThat(done(approvedButInvalid, CopilotStage.SUMMARY, Code.SUMMARY_APPROVED)).isFalse();
    assertThat(stage(approvedButInvalid, CopilotStage.SUMMARY).complete()).isFalse();

    assertThat(done(evaluate(draft(KEYS, WEIGHTS, 3), completeMeta(3), true), CopilotStage.SUMMARY,
        Code.SUMMARY_APPROVED)).isTrue();
  }

  // ---------- Transiciones ----------

  @Test
  void goingBackIsAlwaysAllowedEvenWhenNothingIsComplete() {
    var nothing = evaluate(new ObjectMapper().createObjectNode(), CopilotDraftMeta.empty(), false);

    var result = CopilotStageRules.checkMove(CopilotStage.CASES, CopilotStage.FOCUS, nothing);

    assertThat(result.allowed()).isTrue();
    assertThat(result.code()).isNull();
    assertThat(CopilotStageRules.checkMove(CopilotStage.SUMMARY, CopilotStage.SCOPE, nothing).allowed()).isTrue();
  }

  @Test
  void goingForwardToTheNextStageNeedsTheCurrentStageComplete() {
    var complete = evaluate(draft(KEYS, WEIGHTS, 3), completeMeta(3), true);
    var nothing = evaluate(new ObjectMapper().createObjectNode(), CopilotDraftMeta.empty(), false);

    assertThat(CopilotStageRules.checkMove(CopilotStage.SCOPE, CopilotStage.FOCUS, complete).allowed()).isTrue();

    var blocked = CopilotStageRules.checkMove(CopilotStage.SCOPE, CopilotStage.FOCUS, nothing);
    assertThat(blocked.allowed()).isFalse();
    assertThat(blocked.code()).isEqualTo("COPILOT_STAGE_INCOMPLETE");
  }

  @Test
  void skippingAStageIsInvalidEvenWhenTheCurrentOneIsComplete() {
    var complete = evaluate(draft(KEYS, WEIGHTS, 3), completeMeta(3), true);

    var skipOne = CopilotStageRules.checkMove(CopilotStage.SCOPE, CopilotStage.CRITERIA, complete);

    assertThat(skipOne.allowed()).isFalse();
    assertThat(skipOne.code()).isEqualTo("COPILOT_STAGE_INVALID");
  }

  @Test
  void theTerminalStagesNeverMove() {
    var complete = evaluate(draft(KEYS, WEIGHTS, 3), completeMeta(3), true);

    for (CopilotStage target : CopilotStage.values()) {
      assertThat(CopilotStageRules.checkMove(CopilotStage.DONE, target, complete).code())
          .isEqualTo("COPILOT_STAGE_INVALID");
      assertThat(CopilotStageRules.checkMove(CopilotStage.ABANDONED, target, complete).code())
          .isEqualTo("COPILOT_STAGE_INVALID");
    }
  }

  @Test
  void doneAndAbandonedAreNotReachedByMoving() {
    var complete = evaluate(draft(KEYS, WEIGHTS, 3), completeMeta(3), true);

    assertThat(CopilotStageRules.checkMove(CopilotStage.SUMMARY, CopilotStage.DONE, complete).code())
        .isEqualTo("COPILOT_STAGE_INVALID");
    assertThat(CopilotStageRules.checkMove(CopilotStage.SUMMARY, CopilotStage.ABANDONED, complete).code())
        .isEqualTo("COPILOT_STAGE_INVALID");
  }

  @Test
  void aStageCannotMoveToItself() {
    var complete = evaluate(draft(KEYS, WEIGHTS, 3), completeMeta(3), true);

    assertThat(CopilotStageRules.checkMove(CopilotStage.FOCUS, CopilotStage.FOCUS, complete).code())
        .isEqualTo("COPILOT_STAGE_INVALID");
  }

  // ---------- Cambio de alcance ----------

  @Test
  void aScopeChangeClearsDimensionsCasesSkillsAndSummaryAndReturnsToScope() {
    ObjectNode draft = draft(KEYS, WEIGHTS, 3);
    draft.put("kind", "CHALLENGE");
    draft.put("challenge_id", UUID.randomUUID().toString());
    draft.put("teacher_prompt", "Enfocate en recursión");
    CopilotDraftMeta meta = new CopilotDraftMeta(completeMeta(3).caseStatus(), SkillsDecision.SKIP, true, false,
        List.of(new Edit("dimensions[claridad].description", CopilotPatchAuthor.TEACHER, 2),
            new Edit("teacher_prompt", CopilotPatchAuthor.TEACHER, 3)));

    CopilotStageRules.ScopeReset reset = CopilotStageRules.afterScopeChange(draft, meta);

    assertThat(reset.stage()).isEqualTo(CopilotStage.SCOPE);
    assertThat(reset.bundleDraft().path("dimensions").size()).isZero();
    assertThat(reset.bundleDraft().path("golden_cases").size()).isZero();
    assertThat(reset.bundleDraft().path("teacher_prompt").asText()).isEqualTo("Enfocate en recursión");
    assertThat(reset.draftMeta().caseStatus()).isEmpty();
    // Un desafío vuelve a heredar las skills del curso y no conserva las propias.
    assertThat(reset.draftMeta().skillsDecision()).isEqualTo(SkillsDecision.INHERIT);
    assertThat(reset.bundleDraft().path("skills")).isEmpty();
    assertThat(reset.draftMeta().summaryApproved()).isFalse();
    assertThat(reset.draftMeta().edits()).extracting(Edit::path).containsExactly("teacher_prompt");
  }

  @Test
  void aCourseScopeChangeKeepsTheSkillsDecisionPending() {
    ObjectNode draft = draft(KEYS, WEIGHTS, 3);
    draft.putArray("skills").addObject().put("key", "rubrica-clara");

    CopilotStageRules.ScopeReset reset = CopilotStageRules.afterScopeChange(draft, completeMeta(3));

    assertThat(reset.draftMeta().skillsDecision()).isEqualTo(SkillsDecision.PENDING);
    assertThat(reset.bundleDraft().path("skills")).hasSize(1);
  }

  @Test
  void inheritingTheCourseSkillsCompletesTheSkillsStageWithoutAnyOwnSkill() {
    CopilotDraftMeta inherit = withSkills(completeMeta(3), SkillsDecision.INHERIT);

    assertThat(done(evaluate(draft(KEYS, WEIGHTS, 3), inherit, true), CopilotStage.SKILLS, Code.SKILLS_DECIDED))
        .isTrue();
  }

  @Test
  void theOriginalDraftIsNotModifiedByAScopeChange() {
    ObjectNode draft = draft(KEYS, WEIGHTS, 3);
    CopilotDraftMeta meta = completeMeta(3);

    CopilotStageRules.afterScopeChange(draft, meta);

    assertThat(draft.path("dimensions").size()).isEqualTo(2);
    assertThat(draft.path("golden_cases").size()).isEqualTo(3);
    assertThat(meta.caseStatus()).hasSize(3);
    assertThat(meta.summaryApproved()).isTrue();
  }

  @Test
  void afterAScopeChangeTheFocusStageIsIncompleteAgain() {
    CopilotStageRules.ScopeReset reset = CopilotStageRules.afterScopeChange(draft(KEYS, WEIGHTS, 3),
        completeMeta(3));

    var checklist = evaluate(reset.bundleDraft(), reset.draftMeta(), false);

    assertThat(stage(checklist, CopilotStage.SCOPE).complete()).isTrue();
    assertThat(stage(checklist, CopilotStage.FOCUS).complete()).isFalse();
  }

  // ---------- Helpers ----------

  private static List<StageChecklist> evaluate(JsonNode bundle, CopilotDraftMeta meta, boolean bundleValid) {
    return CopilotStageRules.evaluate(bundle, meta, bundleValid);
  }

  private static StageChecklist stage(List<StageChecklist> checklist, CopilotStage stage) {
    return checklist.stream().filter(c -> c.stage() == stage).findFirst().orElseThrow();
  }

  private static Item item(List<StageChecklist> checklist, CopilotStage stage, Code code) {
    return stage(checklist, stage).items().stream().filter(i -> i.code() == code).findFirst().orElseThrow();
  }

  private static boolean done(List<StageChecklist> checklist, CopilotStage stage, Code code) {
    return item(checklist, stage, code).done();
  }

  /** Borrador de curso con dimensiones (clave, nombre, peso, criterio) y casos con nota en cada dimensión. */
  private static ObjectNode draft(List<String> keys, List<Integer> weights, int cases) {
    ObjectNode root = MAPPER.createObjectNode();
    root.put("schema_version", 2);
    root.put("kind", "COURSE");
    root.putNull("challenge_id");
    ArrayNode dims = root.putArray("dimensions");
    for (int i = 0; i < keys.size(); i++) {
      dims.add(dimension(keys.get(i), weights.get(i)));
    }
    ArrayNode golden = root.putArray("golden_cases");
    for (int i = 0; i < cases; i++) {
      ObjectNode item = golden.addObject();
      ObjectNode scores = item.putObject("reference_scores");
      keys.forEach(key -> scores.put(key, 50));
    }
    return root;
  }

  private static ObjectNode dimension(String key, int weight) {
    ObjectNode dim = MAPPER.createObjectNode();
    dim.put("key", key);
    dim.put("name", "Nombre " + key);
    dim.put("weight", weight);
    dim.put("description", "Criterio de " + key);
    dim.set("levels", levels(key));
    return dim;
  }

  /** Niveles bajo, medio y alto con conducta y ejemplo no vacíos. */
  private static ObjectNode levels(String key) {
    ObjectNode levels = MAPPER.createObjectNode();
    for (String level : List.of("low", "medium", "high")) {
      levels.putObject(level).put("behavior", "Conducta " + level + " de " + key).put("example", "Ejemplo " + level);
    }
    return levels;
  }

  private static ObjectNode dimensionOf(ObjectNode bundle, int position) {
    return (ObjectNode) bundle.get("dimensions").get(position);
  }

  private static List<String> keys(int count) {
    return IntStream.range(0, count).mapToObj(i -> "dim" + i).toList();
  }

  /** Metadatos con todos los casos confirmados y ensayados, skills decididas por SKIP y resumen aprobado. */
  private static CopilotDraftMeta completeMeta(int cases) {
    List<CaseStatus> statuses = IntStream.range(0, cases).mapToObj(CopilotStageRulesTest::confirmed).toList();
    return new CopilotDraftMeta(statuses, SkillsDecision.SKIP, true, false, List.of());
  }

  private static CaseStatus confirmed(int index) {
    return new CaseStatus(index, ReviewStatus.CONFIRMED, RehearsalState.DONE, Map.of("claridad", 70));
  }

  private static CopilotDraftMeta withSkills(CopilotDraftMeta meta, SkillsDecision decision) {
    return new CopilotDraftMeta(meta.caseStatus(), decision, meta.summaryApproved(), meta.ownRubric(), meta.edits());
  }

  private static CopilotDraftMeta withRehearsal(RehearsalState state) {
    List<CaseStatus> statuses = IntStream.range(0, 3)
        .mapToObj(i -> new CaseStatus(i, ReviewStatus.CONFIRMED, state, null))
        .toList();
    return new CopilotDraftMeta(statuses, SkillsDecision.SKIP, true, false, List.of());
  }

  // ---------- Niveles (LEVELS_ALL): obligatorios en CRITERIA ----------

  @Test
  void levelsAllNeedsBehaviorAndExampleForEveryLevelOfEveryDimension() {
    assertThat(done(evaluate(draft(KEYS, WEIGHTS, 3), completeMeta(3), true),
        CopilotStage.CRITERIA, Code.LEVELS_ALL)).isTrue();

    ObjectNode missingHigh = draft(KEYS, WEIGHTS, 3);
    ((ObjectNode) dimensionOf(missingHigh, 1).get("levels")).remove("high");
    assertThat(done(evaluate(missingHigh, completeMeta(3), true), CopilotStage.CRITERIA, Code.LEVELS_ALL)).isFalse();

    ObjectNode blankExample = draft(KEYS, WEIGHTS, 3);
    ((ObjectNode) dimensionOf(blankExample, 0).get("levels").get("medium")).put("example", "  ");
    assertThat(done(evaluate(blankExample, completeMeta(3), true), CopilotStage.CRITERIA, Code.LEVELS_ALL)).isFalse();

    ObjectNode blankBehavior = draft(KEYS, WEIGHTS, 3);
    ((ObjectNode) dimensionOf(blankBehavior, 0).get("levels").get("low")).put("behavior", "");
    assertThat(done(evaluate(blankBehavior, completeMeta(3), true), CopilotStage.CRITERIA, Code.LEVELS_ALL)).isFalse();
  }

  @Test
  void criteriaDoesNotCloseWithoutLevelsEvenWhenEveryCriterionIsWritten() {
    ObjectNode withoutLevels = draft(KEYS, WEIGHTS, 3);
    withoutLevels.get("dimensions").forEach(dim -> ((ObjectNode) dim).remove("levels"));

    var checklist = evaluate(withoutLevels, completeMeta(3), true);

    assertThat(done(checklist, CopilotStage.CRITERIA, Code.CRITERIA_ALL)).isTrue();
    assertThat(done(checklist, CopilotStage.CRITERIA, Code.LEVELS_ALL)).isFalse();
    assertThat(stage(checklist, CopilotStage.CRITERIA).complete()).isFalse();
    assertThat(CopilotStageRules.checkMove(CopilotStage.CRITERIA, CopilotStage.SKILLS, checklist).code())
        .isEqualTo(CopilotStageRules.STAGE_INCOMPLETE);
  }

  @Test
  void criteriaClosesOnlyWithCriteriaAllAndLevelsAll() {
    var complete = evaluate(draft(KEYS, WEIGHTS, 3), completeMeta(3), true);

    assertThat(stage(complete, CopilotStage.CRITERIA).items()).extracting(Item::code)
        .containsExactly(Code.CRITERIA_ALL, Code.LEVELS_ALL);
    assertThat(stage(complete, CopilotStage.CRITERIA).complete()).isTrue();
    assertThat(CopilotStageRules.checkMove(CopilotStage.CRITERIA, CopilotStage.SKILLS, complete).allowed()).isTrue();
  }

  @Test
  void inheritedDimensionsWithoutLevelsLeaveLevelsAllIncompleteAndAreNotInvented() {
    // Desafío con rúbrica del curso: las dimensiones heredadas traen sus niveles. Si no los traen, no se inventan.
    ObjectNode inherited = draft(KEYS, WEIGHTS, 3);
    dimensionOf(inherited, 0).remove("levels");

    assertThat(done(evaluate(inherited, completeMeta(3), true), CopilotStage.CRITERIA, Code.LEVELS_ALL)).isFalse();
    assertThat(dimensionOf(inherited, 0).has("levels")).isFalse();
  }

  // ---------- Desafío que hereda la rúbrica del curso ----------

  @Test
  void aChallengeThatInheritsTheRubricHasFocusAndCriteriaResolved() {
    ObjectNode challenge = draft(List.of(), List.of(), 3);
    challenge.put("kind", "CHALLENGE");
    challenge.put("challenge_id", UUID.randomUUID().toString());
    var inheriting = new CopilotDraftMeta(List.of(), SkillsDecision.INHERIT, false, false, List.of());

    var checklist = evaluate(challenge, inheriting, true);

    assertThat(done(checklist, CopilotStage.FOCUS, Code.DIMENSIONS_COUNT)).isTrue();
    assertThat(done(checklist, CopilotStage.FOCUS, Code.WEIGHTS_SUM_100)).isTrue();
    assertThat(done(checklist, CopilotStage.CRITERIA, Code.CRITERIA_ALL)).isTrue();
    assertThat(done(checklist, CopilotStage.CRITERIA, Code.LEVELS_ALL)).isTrue();
    assertThat(stage(checklist, CopilotStage.SKILLS).complete()).isTrue();
  }

  @Test
  void aChallengeWithItsOwnRubricStillNeedsItsDimensions() {
    ObjectNode challenge = draft(List.of(), List.of(), 3);
    challenge.put("kind", "CHALLENGE");
    challenge.put("challenge_id", UUID.randomUUID().toString());
    var own = new CopilotDraftMeta(List.of(), SkillsDecision.INHERIT, false, true, List.of());

    var checklist = evaluate(challenge, own, true);

    assertThat(done(checklist, CopilotStage.FOCUS, Code.DIMENSIONS_COUNT)).isFalse();
    assertThat(done(checklist, CopilotStage.CRITERIA, Code.CRITERIA_ALL)).isFalse();
  }
}
