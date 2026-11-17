package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.CaseStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.RehearsalState;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.ReviewStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Qué casos se ensayan: la ruta del pedido, los salteados y la conversación de cada caso. */
class CopilotRehearsalPlanTest {

  @Test
  void laRutaDelCasoSeArmaYSeLee() {
    assertThat(CopilotRehearsalPlan.focusOf(2)).isEqualTo("golden_cases[2]");
    assertThat(CopilotRehearsalPlan.focusOf(null)).isNull();
    assertThat(CopilotRehearsalPlan.indexesOf("golden_cases[2]", 3, meta())).containsExactly(2);
  }

  @Test
  void sinPedidoEnsayaTodosMenosLosSalteados() {
    CopilotDraftMeta meta = meta(CaseStatus.initial(0), new CaseStatus(1, ReviewStatus.TO_REVIEW, RehearsalState.SKIPPED, null));

    assertThat(CopilotRehearsalPlan.indexesOf(null, 3, meta)).containsExactly(0, 2);
  }

  @Test
  void unPedidoQueNoEsUnaRutaValidaEquivaleASinPedido() {
    assertThat(CopilotRehearsalPlan.indexesOf("otra cosa", 2, meta())).containsExactly(0, 1);
    assertThat(CopilotRehearsalPlan.indexesOf("golden_cases[x]", 2, meta())).containsExactly(0, 1);
    assertThat(CopilotRehearsalPlan.indexesOf("golden_cases[1", 2, meta())).containsExactly(0, 1);
  }

  @Test
  void unPedidoFueraDeRangoNoEnsayaNada() {
    assertThat(CopilotRehearsalPlan.indexesOf("golden_cases[7]", 2, meta())).isEmpty();
  }

  @Test
  void laConversacionSeLeeDelCaso() {
    ObjectNode golden = new ObjectMapper().createObjectNode();
    golden.putArray("transcript").addObject().put("role", "STUDENT").put("content", "Hola");

    assertThat(CopilotRehearsalPlan.transcriptOf(golden))
        .containsExactly(new ProposedGoldenCase.Turn("STUDENT", "Hola"));
  }

  private static CopilotDraftMeta meta(CaseStatus... statuses) {
    return new CopilotDraftMeta(List.of(statuses), CopilotDraftMeta.SkillsDecision.PENDING, false, false, List.of());
  }
}
