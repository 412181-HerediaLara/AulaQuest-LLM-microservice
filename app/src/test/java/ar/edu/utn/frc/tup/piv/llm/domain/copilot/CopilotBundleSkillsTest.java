package ar.edu.utn.frc.tup.piv.llm.domain.copilot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.SkillsDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchFixtures;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

/** Cómo van las skills en el bundle entregado según INHERIT, SKIP y USE. */
class CopilotBundleSkillsTest {

  private static ObjectNode draft(String kind, boolean withSkills) {
    ObjectNode draft = CopilotPatchFixtures.completeDraft();
    draft.put("kind", kind);
    if (withSkills) {
      draft.putArray("skills").addObject().put("key", "tdd");
      draft.withArray("skills").addObject().put("name", "Propia").put("markdown", "Texto");
    }
    return draft;
  }

  @Test
  void inheritInAChallengeLeavesTheSkillsKeyAbsentSoTheCourseOnesAreInherited() {
    ObjectNode bundle = CopilotBundleSkills.forBundle(draft("CHALLENGE", true), SkillsDecision.INHERIT);

    assertThat(bundle.has("skills")).isFalse();
    assertThat(bundle.path("dimensions")).isNotEmpty();
  }

  @Test
  void skipDeliversAnExplicitEmptyList() {
    ObjectNode bundle = CopilotBundleSkills.forBundle(draft("CHALLENGE", true), SkillsDecision.SKIP);

    assertThat(bundle.has("skills")).isTrue();
    assertThat(bundle.get("skills").isArray()).isTrue();
    assertThat(bundle.get("skills")).isEmpty();
  }

  @Test
  void useDeliversTheChosenList() {
    ObjectNode bundle = CopilotBundleSkills.forBundle(draft("CHALLENGE", true), SkillsDecision.USE);

    assertThat(bundle.get("skills")).hasSize(2);
    assertThat(bundle.get("skills").get(0).get("key").asText()).isEqualTo("tdd");
    assertThat(bundle.get("skills").get(1).get("name").asText()).isEqualTo("Propia");
  }

  @Test
  void useWithoutAListDeliversAnEmptyOneAndPendingKeepsTheDraftList() {
    ObjectNode noList = draft("COURSE", false);
    noList.remove("skills");

    assertThat(CopilotBundleSkills.forBundle(noList, SkillsDecision.USE).get("skills")).isEmpty();
    assertThat(CopilotBundleSkills.forBundle(draft("COURSE", true), SkillsDecision.PENDING).get("skills"))
        .hasSize(2);
  }

  @Test
  void aCourseBundleNeverInheritsSoItGoesWithNoSkills() {
    ObjectNode bundle = CopilotBundleSkills.forBundle(draft("COURSE", true), SkillsDecision.INHERIT);

    assertThat(bundle.get("skills")).isEmpty();
  }

  @Test
  void theInputDraftIsNeverModified() {
    ObjectNode input = draft("CHALLENGE", true);
    JsonNode snapshot = input.deepCopy();

    CopilotBundleSkills.forBundle(input, SkillsDecision.INHERIT);
    CopilotBundleSkills.forBundle(input, SkillsDecision.SKIP);

    assertThat(input).isEqualTo(snapshot);
  }

  @Test
  void aNonObjectDraftYieldsAnObjectWithTheSkillsDecision() {
    JsonNode notAnObject = CopilotPatchFixtures.MAPPER.createArrayNode();

    assertThat(CopilotBundleSkills.forBundle(notAnObject, SkillsDecision.SKIP).get("skills")).isEmpty();
  }

  @Test
  void bothArgumentsAreRequired() {
    assertThatThrownBy(() -> CopilotBundleSkills.forBundle(null, SkillsDecision.USE))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> CopilotBundleSkills.forBundle(draft("COURSE", false), null))
        .isInstanceOf(NullPointerException.class);
  }
}
