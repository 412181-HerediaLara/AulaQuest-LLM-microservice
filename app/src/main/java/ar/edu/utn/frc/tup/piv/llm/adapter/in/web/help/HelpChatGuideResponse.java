package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpChatGuide;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

// Guía con imágenes de una respuesta del chat, en la respuesta HTTP: número,
// título y propósito de la funcionalidad, cantidad de pasos, migas, ruta de
// pantalla, nota, pasos (ubicación y después procedimiento) y repreguntas.
// Los opcionales se omiten cuando no hay dato.
@JsonInclude(JsonInclude.Include.NON_NULL)
public record HelpChatGuideResponse(@JsonProperty("feature_number") String featureNumber, String title,
    String purpose, @JsonProperty("step_count") int stepCount, List<String> location, String route,
    String note, List<Step> steps, List<Suggestion> suggestions) {
  // Un paso: tipo (LOCATION o STEP), número desde 1, texto con negrita si la
  // tiene, sub-ítems e imagen (los dos últimos se omiten si no hay).
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Step(String kind, int number, String text, List<String> details, HelpStepImageResponse image) { }

  /**
   * Una repregunta sugerida.
   *
   * @param label texto del botón
   * @param message mensaje que se envía al chat
   */
  public record Suggestion(String label, String message) { }

  /**
   * Mapea la guía de la aplicación.
   * @param guide guía de la aplicación, o null
   * @return respuesta, o null si no hay guía
   */
  public static HelpChatGuideResponse fromDomain(HelpChatGuide guide) {
    return guide == null ? null : new HelpChatGuideResponse(guide.featureNumber(), guide.title(), guide.purpose(),
        guide.stepCount(), guide.location(), guide.route(), guide.note(), guide.steps().stream()
            .map(step -> new Step(step.kind(), step.number(), step.text(), step.details(),
                HelpStepImageResponse.fromDomain(step.image()))).toList(), guide.suggestions().stream()
            .map(suggestion -> new Suggestion(suggestion.label(), suggestion.message())).toList());
  }
}
