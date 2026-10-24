package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.regex.Pattern;

// Rúbrica predefinida del corrector (D5 del registro 2026-10-23). El docente
// la elige, Tema 04 copia su texto y guarda { id, version }. Cambiar el
// texto es una versión nueva; un id nunca se reutiliza.
/** @param id identificador estable, en inglés y kebab-case
 * @param version versión del texto, desde 1
 * @param title nombre que ve el docente
 * @param description cuándo conviene usarla
 * @param gradingInstructions texto que se copia a la pregunta
 * @param isDefault si es la que se usa cuando la pregunta no trae rúbrica */
public record PredefinedRubric(
    String id,
    int version,
    String title,
    String description,
    String gradingInstructions,
    boolean isDefault) {

  /** Largo máximo del id, el mismo que acepta rubric_ref. */
  public static final int ID_MAX_CHARS = 100;

  /** Largo máximo del texto, el mismo que acepta grading_instructions. */
  public static final int INSTRUCTIONS_MAX_CHARS = 4000;

  /** Primera versión de una rúbrica. */
  private static final int MIN_VERSION = 1;

  /** Forma del id: minúsculas y dígitos separados por guiones. */
  private static final Pattern ID_FORMAT = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");

  /** Exige un id válido, una versión positiva y textos no vacíos.
   * @throws IllegalArgumentException si algún valor no es válido */
  public PredefinedRubric {
    if (id == null || id.length() > ID_MAX_CHARS || !ID_FORMAT.matcher(id).matches()) {
      throw new IllegalArgumentException("El id de la rúbrica predefinida no es válido: " + id);
    }
    if (version < MIN_VERSION) {
      throw new IllegalArgumentException("La versión de la rúbrica va desde 1: " + id);
    }
    requireText(title, "title", id);
    requireText(description, "description", id);
    requireText(gradingInstructions, "gradingInstructions", id);
    if (gradingInstructions.length() > INSTRUCTIONS_MAX_CHARS) {
      throw new IllegalArgumentException(
          "El texto de la rúbrica tiene hasta " + INSTRUCTIONS_MAX_CHARS + " caracteres: " + id);
    }
  }

  private static void requireText(String value, String field, String id) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(field + " es obligatorio en la rúbrica " + id);
    }
  }
}
