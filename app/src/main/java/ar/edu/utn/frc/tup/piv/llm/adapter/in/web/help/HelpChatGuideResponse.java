package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpChatGuide;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record HelpChatGuideResponse(@JsonProperty("feature_number") String featureNumber, String title,
    String purpose, @JsonProperty("step_count") int stepCount, List<String> location, String route,
    String note, List<Step> steps, List<Suggestion> suggestions) {
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Step(String kind, int number, String text, List<String> details, HelpStepImageResponse image) { }
  public record Suggestion(String label, String message) { }
  /**
   * Maps a domain value.
   * @param guide domain value
   * @return response or null
   */
  public static HelpChatGuideResponse fromDomain(HelpChatGuide guide) {
    return guide == null ? null : new HelpChatGuideResponse(guide.featureNumber(), guide.title(), guide.purpose(),
        guide.stepCount(), guide.location(), guide.route(), guide.note(), guide.steps().stream()
            .map(step -> new Step(step.kind(), step.number(), step.text(), step.details(),
                HelpStepImageResponse.fromDomain(step.image()))).toList(), guide.suggestions().stream()
            .map(suggestion -> new Suggestion(suggestion.label(), suggestion.message())).toList());
  }
}
