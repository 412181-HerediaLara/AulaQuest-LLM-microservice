package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.SkillsDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchOp;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Serialización de las operaciones y la decisión de skills del borrador. */
class CopilotDraftJsonSkillsTest {

  @Test
  void removeSkillIsSerializedByKeyOrByName() {
    var ops = CopilotDraftJson.opsToJson(List.of(
        new CopilotPatchOp.RemoveSkill("tdd", null), new CopilotPatchOp.RemoveSkill(null, "Propia")));

    assertThat(ops.get(0).get("op").asText()).isEqualTo("remove_skill");
    assertThat(ops.get(0).get("key").asText()).isEqualTo("tdd");
    assertThat(ops.get(0).has("name")).isFalse();
    assertThat(ops.get(1).get("name").asText()).isEqualTo("Propia");
    assertThat(ops.get(1).has("key")).isFalse();
  }

  @Test
  void theSkillsDecisionOpIsSerializedAsUseSkillsOrInherit() {
    var ops = CopilotDraftJson.opsToJson(List.of(new CopilotPatchOp.SetSkillsDecision(true),
        new CopilotPatchOp.SetSkillsDecision(false), new CopilotPatchOp.SetSkillsDecision(SkillsDecision.INHERIT)));

    assertThat(ops.get(0).get("use_skills").asBoolean()).isTrue();
    assertThat(ops.get(1).get("use_skills").asBoolean()).isFalse();
    assertThat(ops.get(2).get("inherit").asBoolean()).isTrue();
    assertThat(ops.get(2).has("use_skills")).isFalse();
  }

  @Test
  void inheritSurvivesTheMetaRoundTrip() {
    var meta = new CopilotDraftMeta(List.of(), SkillsDecision.INHERIT, false, false, List.of());

    JsonNode json = CopilotDraftJson.toJson(meta, null, List.of());

    assertThat(json.get("skills_decision").asText()).isEqualTo("INHERIT");
    assertThat(CopilotDraftJson.metaOf(json).skillsDecision()).isEqualTo(SkillsDecision.INHERIT);
  }
  @Test
  void proposalsSurviveMetaUpdatesWithoutSharingMutableNodes() {
    var previous = JsonNodeFactory.instance.objectNode();
    previous.putArray("pending_proposals").addObject().put("id", "proposal").put("status", "PENDING");

    var updated = CopilotDraftJson.toJson(CopilotDraftMeta.empty(), previous, List.of());
    previous.withArray("pending_proposals").removeAll();

    assertThat(updated.path("pending_proposals")).hasSize(1);
    assertThat(updated.path("pending_proposals").get(0).path("status").asText()).isEqualTo("PENDING");
  }

}
