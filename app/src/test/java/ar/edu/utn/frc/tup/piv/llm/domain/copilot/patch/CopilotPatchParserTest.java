package ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch;

import static ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchFixtures.MAPPER;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Parser del parche: lista cerrada, tipos, largos, rangos y rutas de violación. */
class CopilotPatchParserTest {

  private static final Set<String> KEYS = Set.of("claridad", "autonomia");

  private static CopilotPatchParser.Parsed parse(String json) {
    try {
      JsonNode node = MAPPER.readTree(json);
      return CopilotPatchParser.parse(node, KEYS);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static List<String> codesWithPaths(CopilotPatchParser.Parsed parsed) {
    return parsed.violations().stream().map(v -> v.path() + "|" + v.code()).toList();
  }

  @Test
  void parsesEveryOperationOfTheClosedList() {
    var parsed = parse("""
        [
          {"op":"set_scope","kind":"CHALLENGE","challenge_id":"b3c1f0a2-6d4e-4f8a-9b7c-2e5d1a3f4c60","own_rubric":true},
          {"op":"upsert_dimension","key":"claridad","name":"Claridad","weight":40,"description":"Explica bien"},
          {"op":"remove_dimension","key":"descartada"},
          {"op":"set_teacher_prompt","text":"Premia que intenten antes."},
          {"op":"select_skill","key":"evaluacion-de-codigo"},
          {"op":"attach_skill_markdown","name":"Pauta","markdown":"Pedir ayuda con contexto."},
          {"op":"remove_skill","key":"evaluacion-de-codigo"},
          {"op":"request_cases","cases":[{"targets":{"claridad":80,"autonomia":30}}]},
          {"op":"set_case_note","case":0,"key":"claridad","score":70},
          {"op":"confirm_case_notes","case":0},
          {"op":"skip_rehearsal","case":1},
          {"op":"approve_summary"},
          {"op":"set_skills_decision","use_skills":false}
        ]
        """);

    assertThat(parsed.valid()).isTrue();
    assertThat(parsed.ops()).hasSize(13);
    assertThat(parsed.ops().stream().map(CopilotPatchOp::op)).containsExactly(
        "set_scope", "upsert_dimension", "remove_dimension", "set_teacher_prompt", "select_skill",
        "attach_skill_markdown", "remove_skill", "request_cases", "set_case_note", "confirm_case_notes", "skip_rehearsal",
        "approve_summary", "set_skills_decision");
  }

  private static final String LEVELS = "\"low\":{\"behavior\":\"b\",\"example\":\"e\"}";

  @Test
  void upsertAndSetLevelsInTheSamePatchParse() {
    var parsed = parse("""
        [{"op":"upsert_dimension","key":"nueva","name":"Nueva","weight":10,"description":"d"},
         {"op":"set_levels","key":"nueva",%s}]
        """.formatted(LEVELS));

    assertThat(parsed.valid()).isTrue();
    assertThat(parsed.ops()).hasSize(2);
  }

  @Test
  void setLevelsBeforeTheUpsertThatCreatesTheDimensionIsRejected() {
    var parsed = parse("""
        [{"op":"set_levels","key":"nueva",%s},
         {"op":"upsert_dimension","key":"nueva","name":"Nueva","weight":10,"description":"d"}]
        """.formatted(LEVELS));

    assertThat(codesWithPaths(parsed)).containsExactly("/patch/0/key|UNKNOWN_DIMENSION");
  }

  @Test
  void anOperationOnAKeyRemovedEarlierInThePatchIsRejected() {
    var parsed = parse("""
        [{"op":"remove_dimension","key":"claridad"},
         {"op":"set_levels","key":"claridad",%s},
         {"op":"set_case_note","case":0,"key":"claridad","score":50}]
        """.formatted(LEVELS));

    assertThat(codesWithPaths(parsed)).containsExactly("/patch/1/key|UNKNOWN_DIMENSION",
        "/patch/2/key|UNKNOWN_DIMENSION");
  }

  @Test
  void requestCasesWithoutCasesPlansSixBalancedTargets() {
    var parsed = parse("[{\"op\":\"request_cases\"}]");
    assertThat(parsed.valid()).isTrue();
    var request = (CopilotPatchOp.RequestCases) parsed.ops().getFirst();
    assertThat(request.cases()).hasSize(6);
    for (String key : KEYS) {
      assertThat(request.cases().stream().map(item -> item.targets().get(key)))
          .containsExactlyInAnyOrder(25, 25, 60, 60, 90, 90);
    }
  }

  @Test
  void requestCasesWithoutCasesTargetsTheAnchorsOfTheDraftDimension() throws Exception {
    JsonNode patch = MAPPER.readTree("[{\"op\":\"request_cases\"}]");

    var parsed = CopilotPatchParser.parse(patch, KEYS,
        java.util.Map.of("claridad", List.of(20, 60, 90), "autonomia", List.of(10, 50, 95)));

    assertThat(parsed.valid()).isTrue();
    var request = (CopilotPatchOp.RequestCases) parsed.ops().getFirst();
    assertThat(request.cases().stream().map(item -> item.targets().get("claridad")))
        .containsExactlyInAnyOrder(20, 20, 60, 60, 90, 90);
    assertThat(request.cases().stream().map(item -> item.targets().get("autonomia")))
        .containsExactlyInAnyOrder(10, 10, 50, 50, 95, 95);
  }

  @Test
  void requestCasesAcceptsAKeyCreatedInTheSamePatch() {
    var parsed = parse("""
        [{"op":"upsert_dimension","key":"nueva","name":"Nueva","weight":10,"description":"d"},
         {"op":"request_cases","cases":[{"targets":{"nueva":70,"claridad":20}}]}]
        """);

    assertThat(parsed.valid()).isTrue();
  }

  @Test
  void aRemovedKeyCannotBeATargetOfALaterRequestCases() {
    var parsed = parse("""
        [{"op":"remove_dimension","key":"claridad"},
         {"op":"request_cases","cases":[{"targets":{"claridad":20}}]}]
        """);

    assertThat(codesWithPaths(parsed)).containsExactly("/patch/1/cases/0/targets/claridad|UNKNOWN_DIMENSION");
  }

  @Test
  void anInvalidUpsertDoesNotMakeItsKeyKnownToLaterOperations() {
    var parsed = parse("""
        [{"op":"upsert_dimension","key":"nueva","weight":150},
         {"op":"set_levels","key":"nueva",%s}]
        """.formatted(LEVELS));

    assertThat(parsed.valid()).isFalse();
    assertThat(codesWithPaths(parsed)).contains("/patch/1/key|UNKNOWN_DIMENSION");
  }

  @Test
  void parsingDoesNotMutateTheCallerKeys() {
    var keys = new java.util.HashSet<>(KEYS);
    CopilotPatchParser.parse(MAPPER.createArrayNode().add(MAPPER.createObjectNode()
        .put("op", "remove_dimension").put("key", "claridad")), keys);

    assertThat(keys).containsExactlyInAnyOrderElementsOf(KEYS);
  }

  @Test
  void unknownOperationIsAViolationWithItsPath() {
    var parsed = parse("""
        [{"op":"approve_summary"}, {"op":"delete_everything"}]
        """);

    assertThat(parsed.ops()).hasSize(1);
    assertThat(codesWithPaths(parsed)).containsExactly("/patch/1/op|UNKNOWN_OP");
  }

  @Test
  void missingOperationNameIsAViolation() {
    var parsed = parse("""
        [{"name":"x"}]
        """);

    assertThat(codesWithPaths(parsed)).containsExactly("/patch/0/op|REQUIRED");
  }

  @Test
  void patchMustBeAnArray() {
    assertThat(codesWithPaths(parse("""
        {"op":"approve_summary"}
        """))).containsExactly("/patch|NOT_ARRAY");
    assertThat(CopilotPatchParser.parse(null, KEYS).violations()).singleElement()
        .satisfies(v -> assertThat(v.code()).isEqualTo(CopilotPatchViolation.NOT_ARRAY));
  }

  @Test
  void tooManyOperationsAreRejectedAsAWhole() {
    String ops = "[" + String.join(",", java.util.Collections.nCopies(
        CopilotPatchParser.MAX_OPS + 1, "{\"op\":\"approve_summary\"}")) + "]";

    var parsed = parse(ops);

    assertThat(parsed.ops()).isEmpty();
    assertThat(codesWithPaths(parsed)).containsExactly("/patch|COUNT_OUT_OF_RANGE");
  }

  @Test
  void scoreOutOfRangeIsAViolation() {
    var parsed = parse("""
        [{"op":"set_case_note","case":0,"key":"claridad","score":101}]
        """);

    assertThat(parsed.ops()).isEmpty();
    assertThat(codesWithPaths(parsed)).containsExactly("/patch/0/score|OUT_OF_RANGE");
  }

  @Test
  void scoreAsTextIsRejected() {
    var parsed = parse("""
        [{"op":"set_case_note","case":0,"key":"claridad","score":"70"}]
        """);

    assertThat(codesWithPaths(parsed)).containsExactly("/patch/0/score|INVALID_TYPE");
  }

  @Test
  void noteForAnUnknownDimensionIsRejected() {
    var parsed = parse("""
        [{"op":"set_case_note","case":0,"key":"inventada","score":70}]
        """);

    assertThat(codesWithPaths(parsed)).containsExactly("/patch/0/key|UNKNOWN_DIMENSION");
  }

  @Test
  void dimensionKeyFollowsTheBundleFormat() {
    var parsed = parse("""
        [{"op":"upsert_dimension","key":"Clave Mal","name":"X","weight":10,"description":"y"}]
        """);

    assertThat(codesWithPaths(parsed)).containsExactly("/patch/0/key|INVALID_KEY");
  }

  @Test
  void weightsOutsideZeroToOneHundredAreRejected() {
    var parsed = parse("""
        [{"op":"upsert_dimension","key":"claridad","weight":150}]
        """);

    assertThat(codesWithPaths(parsed)).containsExactly("/patch/0/weight|OUT_OF_RANGE");
  }

  @Test
  void dimensionNameAndDescriptionHaveMaximumLengths() {
    String longName = "n".repeat(CopilotPatchParser.MAX_NAME + 1);
    String longDescription = "d".repeat(CopilotPatchParser.MAX_DESCRIPTION + 1);
    var parsed = parse("""
        [{"op":"upsert_dimension","key":"claridad","name":"%s","weight":10,"description":"%s"}]
        """.formatted(longName, longDescription));

    assertThat(codesWithPaths(parsed)).containsExactly(
        "/patch/0/name|TOO_LONG", "/patch/0/description|TOO_LONG");
  }

  @Test
  void teacherPromptAndMarkdownHaveTheirOwnLimits() {
    String prompt = "p".repeat(CopilotPatchParser.MAX_TEACHER_PROMPT + 1);
    String markdown = "m".repeat(CopilotPatchParser.MAX_MARKDOWN + 1);
    var parsed = parse("""
        [{"op":"set_teacher_prompt","text":"%s"},
         {"op":"attach_skill_markdown","name":"Pauta","markdown":"%s"}]
        """.formatted(prompt, markdown));

    assertThat(codesWithPaths(parsed)).containsExactly(
        "/patch/0/text|TOO_LONG", "/patch/1/markdown|TOO_LONG");
  }

  @Test
  void skillMarkdownOf4001CharactersIsRejectedAndOf4000IsAccepted() {
    String at4001 = "m".repeat(4001);
    String at4000 = "m".repeat(4000);

    var rejected = parse("[{\"op\":\"attach_skill_markdown\",\"name\":\"Pauta\",\"markdown\":\"" + at4001 + "\"}]");
    var accepted = parse("[{\"op\":\"attach_skill_markdown\",\"name\":\"Pauta\",\"markdown\":\"" + at4000 + "\"}]");

    assertThat(codesWithPaths(rejected)).containsExactly("/patch/0/markdown|TOO_LONG");
    assertThat(rejected.ops()).isEmpty();
    assertThat(accepted.valid()).isTrue();
    assertThat(CopilotPatchParser.MAX_MARKDOWN).isEqualTo(4000);
  }

  @Test
  void requestCasesNeedBetweenOneAndTwelveCasesWithKnownTargets() {
    var thirteenCases = parse("""
        [{"op":"request_cases","cases":[
          {"targets":{"claridad":1}},{"targets":{"claridad":1}},{"targets":{"claridad":1}},
          {"targets":{"claridad":1}},{"targets":{"claridad":1}},{"targets":{"claridad":1}},
          {"targets":{"claridad":1}},{"targets":{"claridad":1}},{"targets":{"claridad":1}},
          {"targets":{"claridad":1}},{"targets":{"claridad":1}},{"targets":{"claridad":1}},
          {"targets":{"claridad":1}}]}]
        """);
    var twelveCases = parse("""
        [{"op":"request_cases","cases":[
          {"targets":{"claridad":1}},{"targets":{"claridad":1}},{"targets":{"claridad":1}},
          {"targets":{"claridad":1}},{"targets":{"claridad":1}},{"targets":{"claridad":1}},
          {"targets":{"claridad":1}},{"targets":{"claridad":1}},{"targets":{"claridad":1}},
          {"targets":{"claridad":1}},{"targets":{"claridad":1}},{"targets":{"claridad":1}}]}]
        """);
    var unknownTarget = parse("""
        [{"op":"request_cases","cases":[{"targets":{"inventada":50}}]}]
        """);
    var valid = parse("""
        [{"op":"request_cases","cases":[{"targets":{"claridad":80,"autonomia":30}}]}]
        """);

    assertThat(codesWithPaths(thirteenCases)).containsExactly("/patch/0/cases|COUNT_OUT_OF_RANGE");
    assertThat(twelveCases.valid()).isTrue();
    assertThat(codesWithPaths(unknownTarget)).containsExactly("/patch/0/cases/0/targets/inventada|UNKNOWN_DIMENSION");
    assertThat(valid.valid()).isTrue();
    assertThat(valid.ops().get(0)).isInstanceOf(CopilotPatchOp.RequestCases.class);
  }

  @Test
  void selectSkillAndSetScopeValidateTheirFields() {
    var scope = parse("""
        [{"op":"set_scope","kind":"BANANA"}]
        """);
    var badUuid = parse("""
        [{"op":"set_scope","kind":"CHALLENGE","challenge_id":"no-es-uuid"}]
        """);

    assertThat(codesWithPaths(scope)).containsExactly("/patch/0/kind|INVALID_VALUE");
    assertThat(codesWithPaths(badUuid)).containsExactly("/patch/0/challenge_id|INVALID_VALUE");
  }

  @Test
  void operationWithoutObjectShapeIsRejected() {
    var parsed = parse("""
        ["approve_summary"]
        """);

    assertThat(codesWithPaths(parsed)).containsExactly("/patch/0|INVALID_TYPE");
  }

  // ----- set_levels: niveles bajo, medio y alto -----

  @Test
  void setLevelsAcceptsOneLevelAndKeepsTheOthersAbsent() {
    var parsed = parse("""
        [{"op":"set_levels","key":"claridad","low":{"behavior":"Pide ayuda sin intentar","example":"¿Me lo resolvés?"}}]
        """);

    assertThat(parsed.valid()).isTrue();
    var op = (CopilotPatchOp.SetLevels) parsed.ops().get(0);
    assertThat(op.low().behavior()).isEqualTo("Pide ayuda sin intentar");
    assertThat(op.medium()).isNull();
    assertThat(op.high()).isNull();
  }

  @Test
  void setLevelsAcceptsAllThreeLevels() {
    var parsed = parse("""
        [{"op":"set_levels","key":"autonomia",
          "low":{"behavior":"b1","example":"e1"},"medium":{"behavior":"b2","example":"e2"},
          "high":{"behavior":"b3","example":"e3"}}]
        """);

    assertThat(parsed.valid()).isTrue();
    var op = (CopilotPatchOp.SetLevels) parsed.ops().get(0);
    assertThat(op.of(CopilotLevel.MEDIUM).example()).isEqualTo("e2");
    assertThat(op.of(CopilotLevel.HIGH).behavior()).isEqualTo("b3");
  }

  @Test
  void setLevelsWithNoLevelAtAllIsAViolation() {
    var parsed = parse("""
        [{"op":"set_levels","key":"claridad"}]
        """);

    assertThat(codesWithPaths(parsed)).containsExactly("/patch/0|REQUIRED");
  }

  @Test
  void setLevelsKeyMustExistInTheDraft() {
    var parsed = parse("""
        [{"op":"set_levels","key":"inventada","low":{"behavior":"b","example":"e"}}]
        """);

    assertThat(codesWithPaths(parsed)).containsExactly("/patch/0/key|UNKNOWN_DIMENSION");
  }

  @Test
  void levelBehaviorAndExampleCannotBeEmpty() {
    var parsed = parse("""
        [{"op":"set_levels","key":"claridad","medium":{"behavior":"  ","example":""}}]
        """);

    assertThat(codesWithPaths(parsed)).containsExactly(
        "/patch/0/medium/behavior|REQUIRED", "/patch/0/medium/example|REQUIRED");
  }

  @Test
  void levelTextHasAMaximumOfOneThousandCharacters() {
    String atLimit = "x".repeat(CopilotPatchParser.MAX_LEVEL);
    String tooLong = "y".repeat(CopilotPatchParser.MAX_LEVEL + 1);

    assertThat(parse("""
        [{"op":"set_levels","key":"claridad","low":{"behavior":"%s","example":"e"}}]
        """.formatted(atLimit)).valid()).isTrue();
    var parsed = parse("""
        [{"op":"set_levels","key":"claridad","high":{"behavior":"b","example":"%s"}}]
        """.formatted(tooLong));

    assertThat(codesWithPaths(parsed)).containsExactly("/patch/0/high/example|TOO_LONG");
  }

  @Test
  void aLevelThatIsNotAnObjectIsAViolation() {
    var parsed = parse("""
        [{"op":"set_levels","key":"claridad","low":"Pide ayuda"}]
        """);

    assertThat(codesWithPaths(parsed)).containsExactly("/patch/0/low|INVALID_TYPE");
  }

  @Test
  void aReferenceScoreSentByTheModelIsDiscardedWithoutViolation() {
    var parsed = parse("""
        [{"op":"set_levels","key":"claridad",
          "low":{"behavior":"b","example":"e","reference_score":99}}]
        """);

    assertThat(parsed.valid()).isTrue();
    assertThat(parsed.ops()).singleElement().isInstanceOf(CopilotPatchOp.SetLevels.class);
  }

  // ----- skills: remove_skill y heredar -----

  @Test
  void removeSkillTakesExactlyOneOfKeyOrName() {
    var byKey = parse("[{\"op\":\"remove_skill\",\"key\":\"tdd\"}]");
    var byName = parse("[{\"op\":\"remove_skill\",\"name\":\"Pauta propia\"}]");

    assertThat(byKey.ops()).containsExactly(new CopilotPatchOp.RemoveSkill("tdd", null));
    assertThat(byName.ops()).containsExactly(new CopilotPatchOp.RemoveSkill(null, "Pauta propia"));
  }

  @Test
  void removeSkillWithNeitherOrBothIsRejectedWithItsPath() {
    var neither = parse("[{\"op\":\"remove_skill\"}]");
    var both = parse("[{\"op\":\"remove_skill\",\"key\":\"tdd\",\"name\":\"Pauta\"}]");

    assertThat(codesWithPaths(neither)).containsExactly("/patch/0/key|REQUIRED");
    assertThat(codesWithPaths(both)).containsExactly("/patch/0/key|REQUIRED");
    assertThat(neither.ops()).isEmpty();
  }

  @Test
  void removeSkillRejectsABadTypeAndATooLongKey() {
    var badType = parse("[{\"op\":\"remove_skill\",\"key\":7}]");
    var tooLong = parse("[{\"op\":\"remove_skill\",\"key\":\"" + "k".repeat(121) + "\"}]");

    assertThat(codesWithPaths(badType)).containsExactly("/patch/0/key|INVALID_TYPE");
    assertThat(codesWithPaths(tooLong)).containsExactly("/patch/0/key|TOO_LONG");
  }

  @Test
  void setSkillsDecisionAcceptsInheritAloneAndRejectsMixesAndFalse() {
    var inherit = parse("[{\"op\":\"set_skills_decision\",\"inherit\":true}]");
    var mixed = parse("[{\"op\":\"set_skills_decision\",\"inherit\":true,\"use_skills\":true}]");
    var notTrue = parse("[{\"op\":\"set_skills_decision\",\"inherit\":false}]");
    var notBoolean = parse("[{\"op\":\"set_skills_decision\",\"inherit\":\"si\"}]");

    assertThat(inherit.ops()).containsExactly(
        new CopilotPatchOp.SetSkillsDecision(CopilotDraftMeta.SkillsDecision.INHERIT));
    assertThat(codesWithPaths(mixed)).containsExactly("/patch/0/inherit|INVALID_VALUE");
    assertThat(codesWithPaths(notTrue)).containsExactly("/patch/0/inherit|INVALID_VALUE");
    assertThat(codesWithPaths(notBoolean)).containsExactly("/patch/0/inherit|INVALID_VALUE");
  }

  @Test
  void setSkillsDecisionWithoutAnyValueStillRequiresUseSkills() {
    assertThat(codesWithPaths(parse("[{\"op\":\"set_skills_decision\"}]")))
        .containsExactly("/patch/0/use_skills|INVALID_TYPE");
    assertThat(parse("[{\"op\":\"set_skills_decision\",\"inherit\":null,\"use_skills\":true}]").ops())
        .containsExactly(new CopilotPatchOp.SetSkillsDecision(true));
  }
}
