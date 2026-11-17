package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

// Perfil del profesor del cuaderno (SDD 19, F9): cómo quiere el alumno que le
// explique el agente. Las opciones salen de un catálogo cerrado; el nombre y
// las indicaciones son texto del alumno. Ningún campo cambia las reglas del
// agente: solo la forma de explicar.
// - displayName: nombre con el que se presenta el agente, o null.
// - tone, teachingStyle, depth, answerLength: opciones del catálogo.
// - instructions: indicaciones libres del alumno, o null.
public record TutorProfile(String displayName, Tone tone, TeachingStyle teachingStyle, Depth depth,
    AnswerLength answerLength, String instructions) {
  /** Largo máximo del nombre del agente. */
  public static final int MAX_NAME_CHARS = 40;
  /** Largo máximo de las indicaciones libres. */
  public static final int MAX_INSTRUCTIONS_CHARS = 300;
  /** Perfil del sistema: el agente del cuaderno sin personalizar. */
  public static final TutorProfile SYSTEM =
      new TutorProfile(null, Tone.FRIENDLY, TeachingStyle.STEP_BY_STEP, Depth.INTERMEDIATE, AnswerLength.NORMAL, null);
  /** Un nombre solo lleva letras, números, espacios y signos de nombre. */
  private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N} .'-]+");

  /** Valida el perfil: las opciones son obligatorias y los textos, si
   * vienen, no pueden estar en blanco ni pasarse del largo. */
  public TutorProfile {
    Objects.requireNonNull(tone, "tone");
    Objects.requireNonNull(teachingStyle, "teachingStyle");
    Objects.requireNonNull(depth, "depth");
    Objects.requireNonNull(answerLength, "answerLength");
    if (displayName != null && (displayName.isBlank() || displayName.length() > MAX_NAME_CHARS
        || !NAME.matcher(displayName).matches())) {
      throw new IllegalArgumentException("El nombre del profesor no es válido");
    }
    if (instructions != null && (instructions.isBlank() || instructions.length() > MAX_INSTRUCTIONS_CHARS)) {
      throw new IllegalArgumentException("Las indicaciones no son válidas");
    }
  }

  /** Opciones elegidas; una ausente toma la de por defecto.
   * @param tone trato, o {@code null}
   * @param teachingStyle forma de explicar, o {@code null}
   * @param depth nivel de detalle, o {@code null}
   * @param answerLength extensión, o {@code null}
   * @return el perfil sin nombre ni indicaciones */
  public static TutorProfile of(Tone tone, TeachingStyle teachingStyle, Depth depth, AnswerLength answerLength) {
    return new TutorProfile(null, tone != null ? tone : Tone.FRIENDLY,
        teachingStyle != null ? teachingStyle : TeachingStyle.STEP_BY_STEP,
        depth != null ? depth : Depth.INTERMEDIATE, answerLength != null ? answerLength : AnswerLength.NORMAL, null);
  }

  /** @param name nombre del agente; en blanco cuenta como ausente
   * @param text indicaciones libres; en blanco cuentan como ausentes
   * @return el mismo perfil con esos textos */
  public TutorProfile withText(String name, String text) {
    return new TutorProfile(blankToNull(name), tone, teachingStyle, depth, answerLength, blankToNull(text));
  }

  /** @return si es el agente del cuaderno sin personalizar */
  public boolean isSystemDefault() {
    return SYSTEM.equals(this);
  }

  private static String blankToNull(String text) {
    return text == null || text.isBlank() ? null : text.strip();
  }

  /** @param type catálogo
   * @param value nombre de la opción, sin importar mayúsculas
   * @param <E> catálogo
   * @return la opción, o vacío si no está en el catálogo */
  public static <E extends Enum<E>> Optional<E> option(Class<E> type, String value) {
    if (value == null) {
      return Optional.empty();
    }
    String clean = value.strip().toUpperCase(Locale.ROOT);
    for (E option : type.getEnumConstants()) {
      if (option.name().equals(clean)) {
        return Optional.of(option);
      }
    }
    return Optional.empty();
  }

  /** @param option opción de un catálogo
   * @return el nombre que viaja por HTTP, en minúsculas */
  public static String wire(Enum<?> option) {
    return option.name().toLowerCase(Locale.ROOT);
  }

  /** Trato del agente. */
  public enum Tone {
    /** Cercano y cálido (por defecto). */
    FRIENDLY,
    /** Formal y respetuoso. */
    FORMAL,
    /** Motivador: alienta y reconoce los avances. */
    ENCOURAGING,
    /** Directo: va al punto, sin rodeos. */
    DIRECT
  }

  /** Cómo explica. */
  public enum TeachingStyle {
    /** Paso a paso (por defecto). */
    STEP_BY_STEP,
    /** Apoyado en los ejemplos de las fuentes. */
    EXAMPLES,
    /** Con analogías de la vida cotidiana. */
    ANALOGIES,
    /** Socrático: guía con preguntas antes de explicar. */
    SOCRATIC
  }

  /** Nivel de detalle y de vocabulario técnico. */
  public enum Depth {
    /** Básico: palabras simples. */
    BASIC,
    /** Intermedio (por defecto). */
    INTERMEDIATE,
    /** Avanzado: vocabulario técnico y más detalle. */
    ADVANCED
  }

  /** Extensión de las respuestas, siempre dentro del tope del chat. */
  public enum AnswerLength {
    /** Un párrafo corto. */
    BRIEF,
    /** Hasta tres párrafos cortos (por defecto). */
    NORMAL
  }
}
