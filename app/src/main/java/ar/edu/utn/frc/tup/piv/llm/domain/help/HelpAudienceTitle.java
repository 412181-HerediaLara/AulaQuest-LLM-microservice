package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.text.Normalizer;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Audiencia que declara un manual en el título de su portada. */
public final class HelpAudienceTitle {

  /** Título de portada con la audiencia a la que se dirige. */
  private static final Pattern TITLE = Pattern.compile(
      "manual\\s+de\\s+ayuda\\s+para\\s+(?:los\\s+|las\\s+)?(estudiantes|alumnos|docentes|profesores|gestores|administradores)");

  private HelpAudienceTitle() {
  }

  /**
   * @param text texto de la portada
   * @return audiencia declarada; vacío sin título o con dos audiencias distintas
   */
  public static Optional<HelpAudience> declaredIn(String text) {
    if (text == null) {
      return Optional.empty();
    }
    String normalized = Normalizer.normalize(text, Normalizer.Form.NFD)
        .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    Matcher matcher = TITLE.matcher(normalized);
    Set<HelpAudience> declared = EnumSet.noneOf(HelpAudience.class);
    while (matcher.find()) {
      declared.add(audienceOf(matcher.group(1)));
    }
    // Dos audiencias distintas en la portada no dejan claro a quién se dirige.
    return declared.size() == 1 ? Optional.of(declared.iterator().next()) : Optional.empty();
  }

  private static HelpAudience audienceOf(String word) {
    return switch (word) {
      case "estudiantes", "alumnos" -> HelpAudience.STUDENT;
      case "docentes", "profesores" -> HelpAudience.PROFESSOR;
      case "gestores" -> HelpAudience.GESTOR;
      default -> HelpAudience.ADMIN;
    };
  }
}
