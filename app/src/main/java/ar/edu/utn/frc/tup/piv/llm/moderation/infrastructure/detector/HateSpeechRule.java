package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.detector;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Regla de odio del respaldo sin IA: exige un grupo y un agravio cercanos. */
final class HateSpeechRule {

  /** Palabras que puede haber antes del grupo. */
  private static final int HATE_BEFORE = 6;
  /** Palabras que puede haber después del grupo. */
  private static final int HATE_AFTER = 4;
  /** Índice del primer token. */
  private static final int FIRST_TOKEN = 0;
  /** Distancia entre una cópula y el sujeto que la precede. */
  private static final int SUBJECT_OFFSET = 2;
  /** Grupos cuyo nombre también designa cosas: exigen contexto de persona. */
  private static final Set<String> AMBIGUOUS_TARGETS =
      Set.of("negro", "negros", "negra", "negras", "gay", "gays");
  /** Palabras que pueden preceder a un target ambiguo cuando es una persona. */
  private static final Set<String> PERSON_MARKERS = Set.of(
      "el", "la", "los", "las", "un", "una", "unos", "unas", "este", "esta", "estos",
      "estas", "ese", "esa", "esos", "esas", "aquel", "aquella", "todos", "todas",
      "mi", "mis", "tu", "tus", "su", "sus", "vos", "hola", "ellos", "ellas",
      "nosotros", "nosotras", "ustedes", "alumnos", "alumnas", "estudiantes",
      "profesores", "profesoras", "personas", "gente", "hombres", "mujeres",
      "chicos", "chicas", "vecinos", "vecinas", "companeros", "companeras");
  /** Cópulas: el sujeto va antes y decide si el target es una persona. */
  private static final Set<String> COPULAS = Set.of("es", "eres", "son", "sos");

  /** Patrones derogatorios. */
  private final List<Pattern> patterns;
  /** Marcadores de grupo. */
  private final List<List<String>> targets;

  /** @param patternsParam patrones derogatorios
   * @param targetsParam marcadores de grupo */
  HateSpeechRule(List<Pattern> patternsParam, List<List<String>> targetsParam) {
    this.patterns = patternsParam;
    this.targets = targetsParam;
  }

  /** @param clauses palabras normalizadas de cada cláusula
   * @return {@code true} si hay un agravio cerca de un grupo */
  boolean matches(List<List<String>> clauses) {
    if (patterns.isEmpty() || targets.isEmpty()) {
      return false;
    }
    return clauses.stream().anyMatch(this::matchesClause);
  }

  private boolean matchesClause(List<String> tokens) {
    for (List<String> target : targets) {
      for (int start = 0; start < tokens.size(); start++) {
        if (!matchesAt(tokens, target, start)
            || isAmbiguousWithoutPerson(tokens, target, start)) {
          continue;
        }
        int from = Math.max(0, start - HATE_BEFORE);
        int to = Math.min(tokens.size(), start + target.size() + HATE_AFTER);
        String window = " " + String.join(" ", tokens.subList(from, to)) + " ";
        if (anyFinds(window)) {
          return true;
        }
      }
    }
    return false;
  }

  private static boolean isAmbiguousWithoutPerson(
      List<String> tokens, List<String> target, int start) {
    if (!AMBIGUOUS_TARGETS.contains(target.get(0)) || start == FIRST_TOKEN) {
      return false;
    }
    String previous = tokens.get(start - 1);
    return !PERSON_MARKERS.contains(previous)
        && (!COPULAS.contains(previous)
            || start >= SUBJECT_OFFSET
                && !PERSON_MARKERS.contains(tokens.get(start - SUBJECT_OFFSET)));
  }

  private boolean anyFinds(String text) {
    return patterns.stream().anyMatch(pattern -> pattern.matcher(text).find());
  }

  private static boolean matchesAt(List<String> tokens, List<String> sequence, int start) {
    return start + sequence.size() <= tokens.size()
        && tokens.subList(start, start + sequence.size()).equals(sequence);
  }
}
