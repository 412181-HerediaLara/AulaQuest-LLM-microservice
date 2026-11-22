package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchApplier;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchFixtures;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchOp;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchViolation;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Parseo de la respuesta del modelo: una fila del guion de copiloto-prompt-v1.md §3 por prueba, envoltorio,
 * JSON inválido, largos, operaciones, saneado y la cadena parser + aplicador con autor COPILOT. */
class CopilotReplyParserTest {

  private static final Set<String> KEYS = Set.of("claridad", "autonomia");

  private static CopilotReplyParser.Parsed parse(String raw) {
    return CopilotReplyParser.parse(raw, KEYS);
  }

  private static List<String> codes(CopilotReplyParser.Parsed parsed) {
    return parsed.violations().stream().map(v -> v.path() + "|" + v.code()).toList();
  }

  private static String reply(String message, String patch, String options, String stage) {
    return "{\"message\":\"" + message + "\",\"patch\":" + patch + ",\"quick_options\":" + options
        + ",\"stage_suggestion\":" + stage + "}";
  }

  @Test
  void scopeRowOfTheGuion() {
    var parsed = parse(reply("Vas a calibrar el desafío de recursión. ¿Usa la rúbrica del curso o una propia?",
        "[{\"op\":\"set_scope\",\"kind\":\"CHALLENGE\",\"challenge_id\":\"b3c1f0a2-6d4e-4f8a-9b7c-2e5d1a3f4c60\","
            + "\"own_rubric\":false}]",
        "[\"Usar la del curso\",\"Hacer una propia\"]", "null"));

    assertThat(parsed.valid()).isTrue();
    assertThat(parsed.reply().ops()).singleElement().isInstanceOf(CopilotPatchOp.SetScope.class);
    assertThat(parsed.reply().quickOptions()).containsExactly("Usar la del curso", "Hacer una propia");
    assertThat(parsed.reply().stageSuggestion()).isNull();
  }

  @Test
  void focusRowAddsDimensionsWithWeights() {
    var parsed = parse(reply("Te propongo tres dimensiones con pesos que suman 100.",
        "[{\"op\":\"upsert_dimension\",\"key\":\"autonomia\",\"name\":\"Autonomía\",\"weight\":40,"
            + "\"description\":\"Intenta antes de preguntar\"},"
            + "{\"op\":\"upsert_dimension\",\"key\":\"claridad\",\"name\":\"Claridad\",\"weight\":60,"
            + "\"description\":null}]",
        "[\"Sí, así\",\"Cambiar pesos\"]", "\"CRITERIA\""));

    assertThat(parsed.valid()).isTrue();
    assertThat(parsed.reply().ops()).hasSize(2).allMatch(CopilotPatchOp.UpsertDimension.class::isInstance);
    assertThat(parsed.reply().stageSuggestion()).isEqualTo(CopilotStage.CRITERIA);
  }

  @Test
  void focusRowRemovesADimension() {
    var parsed = parse(reply("Saco Eficiencia y reparto el peso.",
        "[{\"op\":\"remove_dimension\",\"key\":\"eficiencia\"},"
            + "{\"op\":\"upsert_dimension\",\"key\":\"claridad\",\"weight\":100}]",
        "[]", "null"));

    assertThat(parsed.valid()).isTrue();
    assertThat(parsed.reply().ops().get(0)).isInstanceOf(CopilotPatchOp.RemoveDimension.class);
  }

  @Test
  void criteriaRowSetsDescriptions() {
    var parsed = parse(reply("Te dejo un criterio por dimensión.",
        "[{\"op\":\"upsert_dimension\",\"key\":\"claridad\",\"description\":\"Nombra el error exacto\"},"
            + "{\"op\":\"upsert_dimension\",\"key\":\"autonomia\",\"description\":\"Intenta antes de pedir ayuda\"}]",
        "[\"Está bien\",\"Cambiar\"]", "\"SKILLS\""));

    assertThat(parsed.valid()).isTrue();
    var first = (CopilotPatchOp.UpsertDimension) parsed.reply().ops().get(0);
    assertThat(first.description()).isEqualTo("Nombra el error exacto");
    assertThat(parsed.reply().stageSuggestion()).isEqualTo(CopilotStage.SKILLS);
  }

  @Test
  void focusedCriteriaRowChangesOnlyTheFocusedDescription() {
    var parsed = parse(reply("Ajusté el criterio de Claridad.",
        "[{\"op\":\"upsert_dimension\",\"key\":\"claridad\",\"description\":\"Habla del error exacto\"}]",
        "[]", "null"));

    assertThat(parsed.valid()).isTrue();
    assertThat(parsed.reply().ops()).singleElement()
        .isEqualTo(new CopilotPatchOp.UpsertDimension("claridad", null, null, "Habla del error exacto"));
  }

  @Test
  void skillsRowWithEmptyPatchSuggestsCases() {
    var parsed = parse(reply("Listo, seguimos sin pautas propias.", "[]", "[\"Armar casos\"]", "\"CASES\""));

    assertThat(parsed.valid()).isTrue();
    assertThat(parsed.reply().ops()).isEmpty();
    assertThat(parsed.reply().stageSuggestion()).isEqualTo(CopilotStage.CASES);
  }

  @Test
  void skillsDecisionIsAllowedForTheModel() {
    var parsed = parse(reply("Seguimos sin skills.", "[{\"op\":\"set_skills_decision\",\"use_skills\":false}]",
        "[]", "null"));

    assertThat(parsed.valid()).isTrue();
    assertThat(parsed.reply().ops()).singleElement()
        .isEqualTo(new CopilotPatchOp.SetSkillsDecision(false));
  }

  @Test
  void casesRowRequestsFourCasesWithMixedTargets() {
    var parsed = parse(reply("Estoy armando las conversaciones.",
        "[{\"op\":\"request_cases\",\"cases\":["
            + "{\"targets\":{\"claridad\":80,\"autonomia\":30}},"
            + "{\"targets\":{\"claridad\":20,\"autonomia\":90}},"
            + "{\"targets\":{\"claridad\":50,\"autonomia\":50}},"
            + "{\"targets\":{\"claridad\":90,\"autonomia\":10}}]}]",
        "[]", "null"));

    assertThat(parsed.valid()).isTrue();
    var request = (CopilotPatchOp.RequestCases) parsed.reply().ops().get(0);
    assertThat(request.cases()).hasSize(4);
    assertThat(request.cases().get(0).targets()).containsEntry("claridad", 80).containsEntry("autonomia", 30);
  }

  @Test
  void setCaseNoteRowParsesButTheApplierRejectsItFromTheModel() {
    var parsed = parse(reply("Lo anoto en la tabla de casos.",
        "[{\"op\":\"set_case_note\",\"case\":1,\"key\":\"autonomia\",\"score\":20}]", "[]", "null"));

    assertThat(parsed.valid()).isTrue();
    assertThat(parsed.reply().ops()).singleElement()
        .isEqualTo(new CopilotPatchOp.SetCaseNote(1, "autonomia", 20));
  }

  @Test
  void rehearsalAndSummaryRowsWithEmptyPatch() {
    var rehearsal = parse(reply("La diferencia viene del criterio de Autonomía. ¿Ajusto el criterio o la nota?",
        "[]", "[\"Ajustar criterio\",\"Ajustar nota\"]", "null"));
    var summary = parse(reply("Resumen: 3 dimensiones, 4 casos, sin skills. ¿Está listo para la revisión final?",
        "[]", "[\"Sí, está listo\",\"Quiero cambiar algo\"]", "null"));

    assertThat(rehearsal.valid()).isTrue();
    assertThat(rehearsal.reply().ops()).isEmpty();
    assertThat(summary.valid()).isTrue();
    assertThat(summary.reply().stageSuggestion()).isNull();
  }

  @Test
  void jsonFenceIsRemoved() {
    var parsed = parse("```json\n" + reply("Hola.", "[]", "[]", "null") + "\n```");

    assertThat(parsed.valid()).isTrue();
    assertThat(parsed.reply().message()).isEqualTo("Hola.");
  }

  @Test
  void textAroundTheJsonIsRejected() {
    var prose = parse("Aquí va la respuesta:\n" + reply("Hola.", "[]", "[]", "null"));
    var withFence = parse("Aquí va:\n```json\n" + reply("Hola.", "[]", "[]", "null") + "\n```");
    var trailing = parse(reply("Hola.", "[]", "[]", "null") + " gracias");

    assertThat(codes(prose)).containsExactly("/|NOT_JSON");
    assertThat(codes(withFence)).containsExactly("/|NOT_JSON");
    assertThat(codes(trailing)).containsExactly("/|NOT_JSON");
  }

  @Test
  void invalidJsonIsRejected() {
    var parsed = parse("{message: 'hola'}");

    assertThat(parsed.valid()).isFalse();
    assertThat(codes(parsed)).containsExactly("/|NOT_JSON");
  }

  @Test
  void emptyResponseIsRejected() {
    assertThat(codes(parse("   "))).containsExactly("/|NOT_JSON");
    assertThat(codes(parse(null))).containsExactly("/|NOT_JSON");
  }

  @Test
  void rootMustBeAnObject() {
    assertThat(codes(parse("[1,2]"))).containsExactly("/|NOT_OBJECT");
  }

  @Test
  void emptyMessageIsRejected() {
    assertThat(codes(parse(reply("   ", "[]", "[]", "null")))).containsExactly("/message|REQUIRED");
    assertThat(codes(parse(reply("<b></b>", "[]", "[]", "null")))).containsExactly("/message|REQUIRED");
  }

  @Test
  void messageOfMoreThanTwelveHundredCharactersIsRejectedNotCut() {
    String tooLong = "a".repeat(1201);
    var parsed = parse(reply(tooLong, "[]", "[]", "null"));

    assertThat(parsed.valid()).isFalse();
    assertThat(codes(parsed)).containsExactly("/message|TOO_LONG");
  }

  @Test
  void messageOfExactlyTwelveHundredCharactersIsAccepted() {
    var parsed = parse(reply("a".repeat(1200), "[]", "[]", "null"));

    assertThat(parsed.valid()).isTrue();
    assertThat(parsed.reply().message()).hasSize(1200);
  }

  @Test
  void unknownOperationIsRejectedWithItsPath() {
    var parsed = parse(reply("Borro todo.", "[{\"op\":\"borrar_todo\"}]", "[]", "null"));

    assertThat(parsed.valid()).isFalse();
    assertThat(codes(parsed)).containsExactly("/patch/0/op|UNKNOWN_OP");
  }

  @Test
  void requestCasesWithUnknownDimensionIsRejected() {
    var parsed = parse(reply("Armo casos.",
        "[{\"op\":\"request_cases\",\"cases\":[{\"targets\":{\"fantasia\":50}}]}]", "[]", "null"));

    assertThat(codes(parsed)).containsExactly("/patch/0/cases/0/targets/fantasia|UNKNOWN_DIMENSION");
  }

  @Test
  void tooManyQuickOptionsAreRejected() {
    var parsed = parse(reply("Elegí.", "[]", "[\"a\",\"b\",\"c\",\"d\",\"e\"]", "null"));

    assertThat(codes(parsed)).containsExactly("/quick_options|COUNT_OUT_OF_RANGE");
  }

  @Test
  void quickOptionOfMoreThanEightyCharactersIsRejected() {
    var parsed = parse(reply("Elegí.", "[]", "[\"" + "b".repeat(81) + "\"]", "null"));

    assertThat(codes(parsed)).containsExactly("/quick_options/0|TOO_LONG");
  }

  @Test
  void numberedQuickOptionsLoseTheirPrefixAndStayCompleteAnswers() {
    var parsed = parse(reply("Elegí una.", "[]",
        "[\"1) Conservar los tres criterios\", \"a. Quiero cambiar el peso\", \"2) Otra cosa\"]", "null"));

    assertThat(parsed.valid()).isTrue();
    assertThat(parsed.reply().quickOptions())
        .containsExactly("Conservar los tres criterios", "Quiero cambiar el peso", "Otra cosa");
  }

  @Test
  void aGuideModeFromTheModelIsDiscardedWithAWarningAndIsNotAnError() {
    var parsed = parse(reply("Sigo.", "[{\"op\":\"set_guide_mode\",\"mode\":\"DIRECT\",\"lang\":\"es\"}]",
        "[]", "null"));

    assertThat(parsed.valid()).isTrue();
    assertThat(parsed.reply().ops()).isEmpty();
    assertThat(parsed.warnings()).singleElement().asString().contains("set_guide_mode");
  }

  @Test
  void zeroQuickOptionsIsAccepted() {
    var parsed = parse(reply("Contame más.", "[]", "[]", "null"));

    assertThat(parsed.valid()).isTrue();
    assertThat(parsed.reply().quickOptions()).isEmpty();
  }

  @Test
  void htmlAndLinksAreRemovedFromTheMessage() {
    var parsed = parse(reply("<b>Hola</b> mirá https://x.y/z y [esta guía](https://a.b) y www.foo.com",
        "[]", "[]", "null"));

    assertThat(parsed.valid()).isTrue();
    assertThat(parsed.reply().message()).isEqualTo("Hola mirá y esta guía y");
  }

  @Test
  void htmlAndLinksAreRemovedFromQuickOptions() {
    var parsed = parse(reply("Elegí.", "[]", "[\"<i>Usar la del curso</i>\",\"ver https://x.y\"]", "null"));

    assertThat(parsed.valid()).isTrue();
    assertThat(parsed.reply().quickOptions()).containsExactly("Usar la del curso", "ver");
  }

  @Test
  void controlCharactersAreRemoved() {
    var parsed = parse(reply("Hola\\u0007 mundo", "[]", "[]", "null"));

    assertThat(parsed.valid()).isTrue();
    assertThat(parsed.reply().message()).isEqualTo("Hola mundo");
  }

  @Test
  void invalidStageIsDiscardedWithAWarningAndTheTurnStaysValid() {
    var parsed = parse(reply("Hola.", "[]", "[]", "\"MAGIA\""));

    assertThat(parsed.valid()).isTrue();
    assertThat(parsed.reply().stageSuggestion()).isNull();
    assertThat(parsed.warnings()).hasSize(1);
  }

  @Test
  void teacherOnlyOperationsFromTheModelAreParsedButNeverApplied() {
    var parsed = parse(reply("Lo cargo.",
        "[{\"op\":\"set_case_note\",\"case\":0,\"key\":\"claridad\",\"score\":70},"
            + "{\"op\":\"confirm_case_notes\",\"case\":0},"
            + "{\"op\":\"skip_rehearsal\",\"case\":0},"
            + "{\"op\":\"approve_summary\"}]", "[]", "null"));
    assertThat(parsed.valid()).isTrue();
    JsonNode before = CopilotPatchFixtures.completeDraft();
    CopilotPatchApplier.Result result = CopilotPatchApplier.apply(CopilotPatchFixtures.completeDraft(),
        CopilotDraftMeta.empty(), parsed.reply().ops(),
        new CopilotPatchApplier.Turn(CopilotPatchAuthor.COPILOT, null, 1));

    assertThat(result.valid()).isFalse();
    assertThat(result.applied()).isEmpty();
    assertThat(result.violations()).extracting(CopilotPatchViolation::code)
        .containsOnly(CopilotPatchViolation.NOT_ALLOWED_FOR_AUTHOR);
    assertThat(result.violations()).hasSize(4);
    assertThat(result.bundleDraft()).isEqualTo(before);
  }

  @Test
  void skillsDecisionFromTheModelIsApplied() {
    var parsed = parse(reply("Usamos las pautas.", "[{\"op\":\"set_skills_decision\",\"use_skills\":true}]",
        "[]", "null"));

    CopilotPatchApplier.Result result = CopilotPatchApplier.apply(CopilotPatchFixtures.completeDraft(),
        CopilotDraftMeta.empty(), parsed.reply().ops(),
        new CopilotPatchApplier.Turn(CopilotPatchAuthor.COPILOT, null, 1));

    assertThat(result.valid()).isTrue();
    assertThat(result.draftMeta().skillsDecision()).isEqualTo(CopilotDraftMeta.SkillsDecision.USE);
  }
}
