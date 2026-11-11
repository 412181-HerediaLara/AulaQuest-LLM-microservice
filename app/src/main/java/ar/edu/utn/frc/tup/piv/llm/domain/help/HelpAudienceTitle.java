package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Optional;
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
   * @return audiencia declarada, o vacío si el texto no trae el título
   */
  public static Optional<HelpAudience> declaredIn(String text) {
    if (text == null) {
      return Optional.empty();
    }
    String normalized = Normalizer.normalize(text, Normalizer.Form.NFD)
        .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    Matcher matcher = TITLE.matcher(normalized);
    if (!matcher.find()) {
      return Optional.empty();
    }
    HelpAudience declared = switch (matcher.group(1)) {
      case "estudiantes", "alumnos" -> HelpAudience.STUDENT;
      case "docentes", "profesores" -> HelpAudience.PROFESSOR;
      case "gestores" -> HelpAudience.GESTOR;
      default -> HelpAudience.ADMIN;
    };
    return Optional.of(declared);
  }
}
