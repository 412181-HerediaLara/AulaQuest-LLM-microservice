package ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.Guide;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.GuideMode;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** El modo de acompañamiento (primera vez o al grano): operación, aplicación y draft_meta. */
class CopilotGuideModeTest {

  private static CopilotPatchParser.Parsed parse(String json) {
    try {
      JsonNode node = CopilotPatchFixtures.MAPPER.readTree(json);
      return CopilotPatchParser.parse(node, Set.of("claridad"));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static CopilotPatchApplier.Result apply(CopilotPatchAuthor author, CopilotDraftMeta meta,
      CopilotPatchOp op) {
    return CopilotPatchApplier.apply(CopilotPatchFixtures.completeDraft(), meta, List.of(op),
        new CopilotPatchApplier.Turn(author, null, 1));
  }

  @Test
  void parsesTheModeWithAndWithoutLanguage() {
    var parsed = parse("[{\"op\":\"set_guide_mode\",\"mode\":\"DIRECT\",\"lang\":\"pt\"},"
        + "{\"op\":\"set_guide_mode\",\"mode\":\"FIRST_TIME\"}]");

    assertThat(parsed.valid()).isTrue();
    assertThat(parsed.ops()).containsExactly(new CopilotPatchOp.SetGuideMode(GuideMode.DIRECT, "pt"),
        new CopilotPatchOp.SetGuideMode(GuideMode.FIRST_TIME, null));
  }

  @Test
  void rejectsAnUnknownModeOrLanguage() {
    assertThat(parse("[{\"op\":\"set_guide_mode\",\"mode\":\"OTRO\"}]").valid()).isFalse();
    assertThat(parse("[{\"op\":\"set_guide_mode\"}]").valid()).isFalse();
    assertThat(parse("[{\"op\":\"set_guide_mode\",\"mode\":\"DIRECT\",\"lang\":\"fr\"}]").valid()).isFalse();
    assertThat(parse("[{\"op\":\"set_guide_mode\",\"mode\":\"DIRECT\",\"lang\":3}]").valid()).isFalse();
  }

  @Test
  void bothAuthorsCanSetTheModeAndTheBundleDoesNotChange() {
    var op = new CopilotPatchOp.SetGuideMode(GuideMode.FIRST_TIME, "en");
    for (CopilotPatchAuthor author : CopilotPatchAuthor.values()) {
      var result = apply(author, CopilotDraftMeta.empty(), op);

      assertThat(result.valid()).isTrue();
      assertThat(result.draftMeta().guide()).isEqualTo(new Guide(GuideMode.FIRST_TIME, "en"));
      assertThat(result.bundleDraft()).isEqualTo(CopilotPatchFixtures.completeDraft());
    }
  }

  @Test
  void theModeSurvivesTheDraftMetaRoundTripAndOtherOps() {
    var chosen = CopilotDraftMeta.empty().withGuide(new Guide(GuideMode.DIRECT, "pt"));
    var json = CopilotDraftJson.toJson(chosen, null, List.of());

    assertThat(json.get("guide_mode").asText()).isEqualTo("DIRECT");
    assertThat(json.get("guide_lang").asText()).isEqualTo("pt");
    assertThat(CopilotDraftJson.metaOf(json).guide()).isEqualTo(new Guide(GuideMode.DIRECT, "pt"));

    var after = apply(CopilotPatchAuthor.COPILOT, chosen, new CopilotPatchOp.SetSkillsDecision(false));
    assertThat(after.draftMeta().guide()).isEqualTo(new Guide(GuideMode.DIRECT, "pt"));
  }

  @Test
  void withoutAChoiceThereIsNoModeInTheJsonAndItDefaultsToSpanish() {
    var json = CopilotDraftJson.toJson(CopilotDraftMeta.empty(), null, List.of());

    assertThat(json.has("guide_mode")).isFalse();
    var guide = CopilotDraftJson.metaOf(json).guide();
    assertThat(guide.chosen()).isFalse();
    assertThat(guide.lang()).isEqualTo("es");
    assertThat(new Guide(GuideMode.DIRECT, "  ").lang()).isEqualTo("es");
    assertThat(new CopilotDraftMeta(List.of(), null, false, false, List.of(), null).guide()).isEqualTo(Guide.UNSET);
  }

  @Test
  void theOpIsSerializedWithModeAndOptionalLanguage() {
    var ops = CopilotDraftJson.opsToJson(List.of(new CopilotPatchOp.SetGuideMode(GuideMode.DIRECT, "es"),
        new CopilotPatchOp.SetGuideMode(GuideMode.FIRST_TIME, null)));

    assertThat(ops.get(0).get("op").asText()).isEqualTo("set_guide_mode");
    assertThat(ops.get(0).get("mode").asText()).isEqualTo("DIRECT");
    assertThat(ops.get(0).get("lang").asText()).isEqualTo("es");
    assertThat(ops.get(1).has("lang")).isFalse();
  }
}
