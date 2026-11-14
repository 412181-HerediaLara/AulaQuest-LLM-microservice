package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepImage;
import java.util.List;

public record HelpChatGuide(String featureNumber, String title, String purpose, int stepCount,
    List<String> location, String route, String note, List<Step> steps, List<Suggestion> suggestions) {
  public record Step(String kind, int number, String text, List<String> details, HelpStepImage image) { }
  public record Suggestion(String label, String message) { }
}
