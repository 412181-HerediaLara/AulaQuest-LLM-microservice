package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.IntStream;
import org.springframework.stereotype.Component;

/**
 * Reconoce cuál de las opciones ofrecidas eligió la persona, sin IA.
 */
@Component
public class HelpOptionPicker {

  /** Palabras máximas de una respuesta corta ("la 2"). */
  private static final int MAX_SHORT_WORDS = 4;

  /** Palabras máximas para elegir una opción nombrándola. */
  private static final int MAX_TITLE_WORDS = 6;

  /** Largo mínimo de una palabra para compararla con un título. */
  private static final int MIN_TITLE_WORD = 4;

  /** Palabras de relleno al elegir una opción. */
  private static final Set<String> FILLER = Set.of("la", "el", "lo", "opcion", "numero", "n", "de", "esa", "ese", "quiero");

  /** Constructor. */
  public HelpOptionPicker() {
    init();
  }

  private void init() {
    // No-op constructor for PMD compliance
  }

  /**
   * Elige una opción ofrecida: por posición («la 2», «la última»)
   * o nombrándola («la de alertas»).
   *
   * @param message mensaje de la persona
   * @param titles títulos de las opciones ofrecidas, en orden
   * @return posición elegida (desde 0), o vacío si no eligió ninguna
   */
  public OptionalInt pickOption(String message, List<String> titles) {
    List<String> tokens = Arrays.asList(HelpText.normalize(message).split(" "));
    if (titles.isEmpty() || tokens.get(0).isEmpty()) {
      return OptionalInt.empty();
    }
    OptionalInt byPosition = byPosition(tokens, titles.size());
    return byPosition.isPresent() ? byPosition : byTitle(tokens, titles);
  }

  private OptionalInt byPosition(List<String> tokens, int size) {
    if (tokens.size() > MAX_SHORT_WORDS || !tokens.stream().allMatch(t -> FILLER.contains(t) || ordinal(t, size) >= 0)) {
      return OptionalInt.empty();
    }
    return tokens.stream().mapToInt(t -> ordinal(t, size)).filter(i -> i >= 0).findFirst();
  }

  // Posición (desde 0) que nombra la palabra, o -1.
  private int ordinal(String token, int size) {
    int index = switch (token) {
      case "1", "primera", "primero", "1ra", "1ro" -> 0;
      case "2", "segunda", "segundo", "2da", "2do" -> 1;
      case "3", "tercera", "tercero", "3ra", "3ro" -> 2;
      case "ultima", "ultimo" -> size - 1;
      default -> -1;
    };
    return index < size ? index : -1;
  }

  private OptionalInt byTitle(List<String> tokens, List<String> titles) {
    if (tokens.size() > MAX_TITLE_WORDS) {
      return OptionalInt.empty();
    }
    int[] scores = titles.stream().mapToInt(title -> overlap(tokens, title)).toArray();
    int best = IntStream.range(0, scores.length).reduce((a, b) -> scores[b] > scores[a] ? b : a).orElse(-1);
    long ties = Arrays.stream(scores).filter(score -> best >= 0 && score == scores[best]).count();
    return best >= 0 && scores[best] > 0 && ties == 1 ? OptionalInt.of(best) : OptionalInt.empty();
  }

  // Palabras del mensaje (de 4 letras o más) que aparecen en el título.
  private int overlap(List<String> tokens, String title) {
    Set<String> titleWords = new HashSet<>(Arrays.asList(HelpText.normalize(title).split(" ")));
    return (int) tokens.stream().filter(t -> t.length() >= MIN_TITLE_WORD && titleWords.contains(t)).count();
  }
}
