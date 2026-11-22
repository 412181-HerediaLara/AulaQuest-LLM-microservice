package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.CaseStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.RehearsalState;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.SkillsDecision;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Cruce de escenarios: un ensayo con el equipo que reescribe los casos del draft_meta no puede
 * borrar la política de casos ni las propuestas pendientes, y el detalle del equipo tiene que
 * quedar en el caso aunque el resto del meta cambie a la vez.
 */
class CopilotDraftMetaCrossTest {

  private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

  @Test
  void aRehearsalKeepsCasesPolicyPendingProposalsAndTeamRehearsalAtOnce() {
    ObjectNode previous = JSON.objectNode();
    previous.put("cases_policy", 2);
    previous.putArray("pending_proposals").addObject().put("id", "propuesta-criterio")
        .put("stage", "CRITERIA").put("status", "PENDING");
    var previousMeta = new CopilotDraftMeta(List.of(), SkillsDecision.SKIP, true, false, List.of());
    ObjectNode withPrevious = CopilotDraftJson.toJson(previousMeta, previous, List.of());

    // Lo que hace el ensayo: escribe las notas y el detalle del equipo en cada caso, sobre el draft vigente.
    ObjectNode team = JSON.objectNode().put("has_differences", true);
    team.putArray("dimensions").addObject().put("key", "claridad").put("outcome", "ARBITER_RESOLVED")
        .put("primary", 60).put("secondary", 75).put("chosen", "SECONDARY").put("rule", "R3").put("final", 75);
    var rehearsed = new CopilotDraftMeta(
        List.of(new CaseStatus(0, ReviewStatus.CONFIRMED, RehearsalState.DONE, Map.of("claridad", 75), null, team)),
        SkillsDecision.SKIP, true, false, List.of());

    JsonNode json = CopilotDraftJson.toJson(rehearsed, withPrevious, List.of());

    assertThat(json.path("cases_policy").asInt()).isEqualTo(2);
    assertThat(CopilotCasesPolicy.newCasesPolicy(json)).isEqualTo(CopilotCasesPolicy.newCasesPolicy(previous));
    assertThat(json.path("pending_proposals")).hasSize(1);
    assertThat(json.at("/pending_proposals/0/status").asText()).isEqualTo("PENDING");
    assertThat(json.at("/pending_proposals/0/stage").asText()).isEqualTo("CRITERIA");

    CopilotDraftMeta back = CopilotDraftJson.metaOf(json);
    assertThat(back.caseStatus()).hasSize(1);
    assertThat(back.caseStatus().get(0).teamRehearsal()).isEqualTo(team);
    assertThat(back.caseStatus().get(0).rehearsalScores()).containsEntry("claridad", 75);
  }
}
