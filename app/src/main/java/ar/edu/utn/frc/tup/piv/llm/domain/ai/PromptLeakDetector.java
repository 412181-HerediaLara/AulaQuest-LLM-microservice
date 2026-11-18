package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Guardarraíl de salida contra la fuga del prompt: detecta si una respuesta
 * repite, palabra por palabra, un tramo de las instrucciones del sistema.
 * Compara ventanas de palabras consecutivas sin mayúsculas, tildes ni
 * puntuación, así que un cambio de formato no la esquiva. */
public final class PromptLeakDetector {
  /** Palabras consecutivas iguales a partir de las cuales hay fuga. */
  public static final int DEFAULT_WINDOW = 8;
  /** Marcas diacríticas que deja la descomposición NFD. */
  private static final Pattern MARKS = Pattern.compile("\\p{M}");
  /** Todo lo que no es letra ni número separa palabras. */
  private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}]+");

  /** Ventanas de palabras de los textos protegidos. */
  private final Set<String> protectedWindows = new HashSet<>();
  /** Tamaño de la ventana. */
  private final int window;

  /** @param protectedTexts instrucciones que la respuesta no puede repetir */
  public PromptLeakDetector(List<String> protectedTexts) {
    this(protectedTexts, DEFAULT_WINDOW);
  }

  /** @param protectedTexts instrucciones que la respuesta no puede repetir
   * @param windowParam palabras consecutivas iguales que cuentan como fuga (>= 1) */
  public PromptLeakDetector(List<String> protectedTexts, int windowParam) {
    if (windowParam <= 0) {
      throw new IllegalArgumentException("La ventana debe ser >= 1: " + windowParam);
    }
    this.window = windowParam;
    for (String text : protectedTexts) {
      protectedWindows.addAll(windows(text));
    }
  }

  /** @param reply respuesta del modelo, puede ser {@code null}
   * @return {@code true} si repite un tramo de las instrucciones protegidas */
  public boolean leaks(String reply) {
    return windows(reply).stream().anyMatch(protectedWindows::contains);
  }

  private List<String> windows(String text) {
    List<String> found = new ArrayList<>();
    if (text == null || text.isBlank()) {
      return found;
    }
    String folded = MARKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFD)).replaceAll("")
        .toLowerCase(Locale.ROOT);
    List<String> words = SEPARATORS.splitAsStream(folded).filter(word -> !word.isEmpty()).toList();
    for (int start = 0; start + window <= words.size(); start++) {
      found.add(String.join(" ", words.subList(start, start + window)));
    }
    return found;
  }
}
