package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.notebook.SummaryPlan;
import java.util.List;
import org.junit.jupiter.api.Test;

class SummaryPlanJsonTest {

  @Test
  void writesAndReadsTheSamePlan() {
    var plan = new SummaryPlan("Microservicios", "Parcial", SummaryPlan.Level.BASIC,
        List.of(new SummaryPlan.Section("s1", "Kafka", "Tópicos", SummaryPlan.Depth.DEEP, true, true)),
        List.of("ejemplos"), List.of("Docker"));

    var read = SummaryPlanJson.read(SummaryPlanJson.write(plan));

    assertThat(read).contains(plan);
  }

  @Test
  void dropsInvalidSectionsAndRejectsWhatIsNotAPlan() {
    assertThat(SummaryPlanJson.read("{\"title\":\"Micro\",\"sections\":[{\"title\":\"\"},{\"title\":\"A\"},5],"
        + "\"emphasis\":[\"x\",null,{\"a\":1}]}").orElseThrow().sections()).hasSize(1);
    assertThat(SummaryPlanJson.read("{\"title\":\"Micro\",\"sections\":[]}")).isEmpty();
    assertThat(SummaryPlanJson.read("[1]")).isEmpty();
    assertThat(SummaryPlanJson.read("{roto")).isEmpty();
    assertThat(SummaryPlanJson.read((String) null)).isEmpty();
    assertThat(SummaryPlanJson.read(" ")).isEmpty();
    assertThat(SummaryPlanJson.read("{\"title\":{\"a\":1},\"sections\":[{\"title\":\"A\"}]}")).isEmpty();
  }
}
