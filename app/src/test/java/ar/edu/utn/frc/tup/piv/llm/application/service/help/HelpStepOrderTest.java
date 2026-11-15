package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import java.util.List;
import org.junit.jupiter.api.Test;

class HelpStepOrderTest {

  @Test
  void proceduresCountStepsStraightThroughSubheadings() {
    String text = "1. Uno\n   - sub\nParte dos\n2. Dos\n3. Tres\nParte tres\n4. Cuatro";

    List<HelpItem> steps = HelpStepOrder.steps(HelpBlockType.PROCEDIMIENTO,
        HelpBlockItems.parse(HelpBlockType.PROCEDIMIENTO, text));

    assertThat(steps).extracting(HelpItem::text).containsExactly("Uno", "Dos", "Tres", "Cuatro");
    assertThat(steps.get(0).children()).hasSize(1);
  }

  @Test
  void locationStepsAreTheLooseParagraphs() {
    String text = "Ruta de Navegación Exacta: Menú › Perfil\nAbrí el menú.\nEntrá a la pestaña.";

    List<HelpItem> steps = HelpStepOrder.steps(HelpBlockType.UBICACION,
        HelpBlockItems.parse(HelpBlockType.UBICACION, text));

    assertThat(steps).extracting(HelpItem::text).containsExactly("Abrí el menú.", "Entrá a la pestaña.");
  }

  @Test
  void otherBlocksHaveNoSteps() {
    for (HelpBlockType type : new HelpBlockType[] {HelpBlockType.LOGICA, HelpBlockType.RESULTADO,
        HelpBlockType.ERRORES}) {
      assertThat(HelpStepOrder.steps(type, HelpBlockItems.parse(type, "Propósito y Concepto: algo\notra línea")))
          .isEmpty();
    }
  }

  @Test
  void emptyInputGivesNoSteps() {
    assertThat(HelpStepOrder.steps(HelpBlockType.PROCEDIMIENTO, List.of())).isEmpty();
    assertThat(HelpStepOrder.steps(HelpBlockType.UBICACION, List.of())).isEmpty();
  }
}
