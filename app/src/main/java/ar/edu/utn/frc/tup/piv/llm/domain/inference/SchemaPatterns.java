package ar.edu.utn.frc.tup.piv.llm.domain.inference;

import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** {@code pattern} de JSON Schema limitado a la sintaxis común entre ECMA-262
 * y Java: sin lookbehind, backreferences ni construcciones propias de Java.
 * Se evalúa con un tope de pasos para que un patrón catastrófico no cuelgue. */
public final class SchemaPatterns {
  /** Largo máximo de un patrón. */
  static final int MAX_LENGTH = 256;
  /** Lecturas de caracteres permitidas al evaluar un patrón. */
  static final long MAX_STEPS = 1_000_000L;
  /** Construcciones rechazadas: lookbehind, backreferences, grupos atómicos,
   * cuantificadores posesivos, comillas y flags en línea de Java. */
  private static final List<Pattern> FORBIDDEN = List.of(
      Pattern.compile("\\(\\?<[=!]"), Pattern.compile("\\\\[1-9]"), Pattern.compile("\\\\k<"),
      Pattern.compile("\\(\\?>"), Pattern.compile("[*+?}]\\+"), Pattern.compile("\\\\[QEAZzGRXhHvV]"),
      Pattern.compile("\\(\\?[a-zA-Z-]+[:)]"), Pattern.compile("\\\\p\\{"));

  private SchemaPatterns() {
  }

  /** @param pattern patrón del esquema
   * @param pointer ruta del esquema, para el error
   * @return el patrón compilado
   * @throws UnsupportedSchemaException si no está en la sintaxis común */
  public static Pattern compile(String pattern, String pointer) {
    if (pattern == null || pattern.isEmpty() || pattern.length() > MAX_LENGTH) {
      throw new UnsupportedSchemaException(pointer, "pattern must have 1 to 256 characters");
    }
    for (Pattern forbidden : FORBIDDEN) {
      if (forbidden.matcher(pattern).find()) {
        throw new UnsupportedSchemaException(pointer, "pattern uses syntax outside ECMA-262 and Java");
      }
    }
    try {
      return Pattern.compile(pattern);
    } catch (PatternSyntaxException e) {
      throw new UnsupportedSchemaException(pointer, "pattern is not a valid regular expression", e);
    }
  }

  /** Como en JSON Schema, el patrón no está anclado: basta con encontrarlo.
   * @param pattern patrón compilado
   * @param value texto a evaluar
   * @return si lo encontró, si no, o si superó el tope de pasos */
  public static Result find(Pattern pattern, String value) {
    try {
      return pattern.matcher(new BoundedText(value, new long[] {MAX_STEPS})).find() ? Result.MATCHES : Result.NO_MATCH;
    } catch (StepLimitExceeded e) {
      return Result.TOO_COMPLEX;
    }
  }

  /** Resultado de evaluar un patrón. */
  public enum Result {
    /** Lo encontró. */
    MATCHES,
    /** No lo encontró. */
    NO_MATCH,
    /** Superó el tope de pasos: cuenta como incumplido. */
    TOO_COMPLEX
  }

  /** Texto que cuenta las lecturas y corta al pasar el tope.
   * @param text texto evaluado
   * @param budget lecturas que quedan (compartidas con los subtextos) */
  private record BoundedText(String text, long[] budget) implements CharSequence {
    @Override
    public char charAt(int index) {
      budget[0]--;
      if (budget[0] < 0) {
        throw new StepLimitExceeded();
      }
      return text.charAt(index);
    }

    @Override
    public int length() {
      return text.length();
    }

    @Override
    public CharSequence subSequence(int start, int end) {
      return new BoundedText(text.substring(start, end), budget);
    }

    @Override
    public String toString() {
      return text;
    }
  }

  /** Corte de una evaluación que superó el tope de pasos. */
  private static final class StepLimitExceeded extends RuntimeException {
    private static final long serialVersionUID = 1L;

    StepLimitExceeded() {
      super("pattern step limit exceeded", null, false, false);
    }
  }
}
