package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/** Valores institucionales y techos del docente.
 * @param switches cuaderno y key del alumno
 * @param defaults archivos y preguntas por defecto
 * @param reset dia y hora del reinicio
 * @param bounds techos para docentes */
public record NotebookInstitutionPolicy(Switches switches, NotebookCoursePolicy defaults, NotebookResetTime reset,
    Bounds bounds) {

  /** Exige todas las partes y defaults dentro de los techos. */
  public NotebookInstitutionPolicy {
    Objects.requireNonNull(switches, "switches");
    Objects.requireNonNull(defaults, "defaults");
    Objects.requireNonNull(reset, "reset");
    Objects.requireNonNull(bounds, "bounds");
    if (!bounds.admits(defaults)) {
      throw new IllegalArgumentException("Los valores de la organización pasan los techos");
    }
    if (!reset.fits(defaults.interactions().period())) {
      throw new IllegalArgumentException("El día del reinicio no corresponde al período");
    }
  }

  /** @param notebookEnabled si los alumnos ven el cuaderno
   * @param studentKeyAllowed si el alumno puede responder con su propia key
   * @param studentKeyDailyLimit tope diario antiabuso con la key propia */
  public record Switches(boolean notebookEnabled, boolean studentKeyAllowed, int studentKeyDailyLimit) {
    /** Tope diario con la key propia cuando nadie lo fijó. */
    public static final int DEFAULT_STUDENT_KEY_DAILY_LIMIT = 300;
    /** Lo más alto que se puede fijar como tope diario con la key propia. */
    public static final int MAX_STUDENT_KEY_DAILY_LIMIT = 1000;

    /** Exige un tope diario positivo. */
    public Switches {
      if (studentKeyDailyLimit <= 0) {
        throw new IllegalArgumentException("El tope diario con la key propia es positivo");
      }
    }

    /** Con el tope diario por defecto.
     * @param notebookParam si los alumnos ven el cuaderno
     * @param studentKeyParam si el alumno puede responder con su propia key */
    public Switches(boolean notebookParam, boolean studentKeyParam) {
      this(notebookParam, studentKeyParam, DEFAULT_STUDENT_KEY_DAILY_LIMIT);
    }
  }

  /** @param fileCeiling lo más alto en archivos
   * @param interactionCeilings lo más alto en preguntas, por período
   * @param interactionDefaults preguntas al cambiar solo el periodo */
  public record Bounds(NotebookFileLimits fileCeiling, Map<InteractionPeriod, Integer> interactionCeilings,
      Map<InteractionPeriod, Integer> interactionDefaults) {
    /** Exige un techo y un default positivos por período, el default debajo del techo. */
    public Bounds {
      Objects.requireNonNull(fileCeiling, "fileCeiling");
      interactionCeilings = complete(interactionCeilings);
      interactionDefaults = complete(interactionDefaults);
      for (InteractionPeriod period : InteractionPeriod.values()) {
        if (interactionDefaults.get(period) > interactionCeilings.get(period)) {
          throw new IllegalArgumentException("El default de " + period + " pasa su techo");
        }
      }
    }

    /** @param policy lo que rige sin valores del curso
     * @return si no pasa ningún techo */
    public boolean admits(NotebookCoursePolicy policy) {
      var files = policy.files();
      return files.maxFiles() <= fileCeiling.maxFiles() && files.maxFileBytes() <= fileCeiling.maxFileBytes()
          && files.maxLinksAndNotes() <= fileCeiling.maxLinksAndNotes()
          && policy.interactions().limit() <= interactionCeilings.get(policy.interactions().period());
    }

    private static Map<InteractionPeriod, Integer> complete(Map<InteractionPeriod, Integer> values) {
      Objects.requireNonNull(values, "values");
      var copy = new EnumMap<InteractionPeriod, Integer>(InteractionPeriod.class);
      copy.putAll(values);
      for (InteractionPeriod period : InteractionPeriod.values()) {
        Integer value = copy.get(period);
        if (value == null || value <= 0) {
          throw new IllegalArgumentException("Falta un valor positivo para " + period);
        }
      }
      return Map.copyOf(copy);
    }
  }
}
