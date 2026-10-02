package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextMessage;
import java.util.Comparator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Texto que se manda al clasificador: cada mensaje con su posición, para que
 * juzgue el candidato y no lo bloquee por un insulto de otro. No manda los ids
 * de los emisores (minimización). Ej.: [-1] llegué / [CANDIDATE] che boludo. */
final class ClassifierInput {

  private ClassifierInput() { }

  /** @param request candidato y contexto
   * @return una línea por mensaje, en orden, con el candidato marcado */
  static String render(ClassificationRequest request) {
    Stream<String> before =
        request.context().stream()
            .filter(m -> m.position() < 0)
            .sorted(Comparator.comparingInt(ContextMessage::position))
            .map(ClassifierInput::line);
    Stream<String> after =
        request.context().stream()
            .filter(m -> m.position() > 0)
            .sorted(Comparator.comparingInt(ContextMessage::position))
            .map(ClassifierInput::line);
    return Stream.of(before, Stream.of("[CANDIDATE] " + request.candidate()), after)
        .flatMap(s -> s)
        .collect(Collectors.joining("\n"));
  }

  /** @param message mensaje de contexto
   * @return la línea etiquetada, con +1 para posiciones positivas */
  private static String line(ContextMessage message) {
    String tag =
        message.position() > 0 ? "+" + message.position() : String.valueOf(message.position());
    return "[" + tag + "] " + message.text();
  }
}
