package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import java.util.ArrayList;
import java.util.List;

/**
 * Único lugar que define el orden de los pasos de un apartado (R6): el
 * índice de un paso es su posición en la lista de {@link #steps}.
 */
public final class HelpStepOrder {

  private HelpStepOrder() {
    // Utilitaria sin estado.
  }

  /**
   * @param type apartado
   * @param items ítems del apartado, como los deja HelpBlockItems.parse
   * @return en PROCEDIMIENTO, los pasos numerados de corrido aunque haya
   *     subtítulos; en UBICACION, los párrafos sueltos (ítems sin
   *     etiqueta); en otro apartado, nada
   */
  public static List<HelpItem> steps(HelpBlockType type, List<HelpItem> items) {
    List<HelpItem> steps = new ArrayList<>();
    if (type == HelpBlockType.PROCEDIMIENTO) {
      for (HelpItem item : items) {
        if (item.label() == null) {
          addIfStep(steps, item);
        } else {
          item.children().forEach(child -> addIfStep(steps, child));
        }
      }
    } else if (type == HelpBlockType.UBICACION) {
      items.forEach(item -> addIfStep(steps, item));
    }
    return List.copyOf(steps);
  }

  // Un subtítulo (con etiqueta, sin texto) no es un paso; sus hijos sí.
  private static void addIfStep(List<HelpItem> steps, HelpItem item) {
    if (item.label() == null && !item.text().isBlank()) {
      steps.add(item);
    }
  }
}
