package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepImage;
import java.util.List;

// Guía con imágenes que acompaña a una respuesta del chat con Paso a paso:
// número, título y propósito de la funcionalidad, cantidad de pasos del
// procedimiento, migas, ruta de pantalla, nota, pasos (ubicación y después
// procedimiento) y repreguntas. Propósito, ruta y nota pueden ser null.
public record HelpChatGuide(String featureNumber, String title, String purpose, int stepCount,
    List<String> location, String route, String note, List<Step> steps, List<Suggestion> suggestions) {
  // Un paso: tipo (LOCATION o STEP), número desde 1, texto con negrita si la
  // tiene, sub-ítems (o null) e imagen (o null).
  public record Step(String kind, int number, String text, List<String> details, HelpStepImage image) { }

  /**
   * Una repregunta sugerida.
   *
   * @param label texto del botón
   * @param message mensaje que se envía al chat
   */
  public record Suggestion(String label, String message) { }
}
