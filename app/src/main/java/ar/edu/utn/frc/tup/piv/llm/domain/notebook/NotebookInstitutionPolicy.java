package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/** Valores institucionales y techos del docente.
 * @param switches cuaderno y key del alumno
 * @param defaults archivos y preguntas por defecto
 * @param reset dia y hora del reinicio
 * @param bounds techos para docentes
 * @param questionPriceCredits precio; 0 es gratis */
public record NotebookInstitutionPolicy(Switches switches, NotebookCoursePolicy defaults, NotebookResetTime reset,
    Bounds bounds, long questionPriceCredits) {

  /** Exige todas las partes, un precio no negativo y defaults dentro de los techos. */
  public NotebookInstitutionPolicy {
    Objects.requireNonNull(switches, "switches");
    Objects.requireNonNull(defaults, "defaults");
    Objects.requireNonNull(reset, "reset");
    Objects.requireNonNull(bounds, "bounds");
    if (questionPriceCredits < 0) {
      throw new IllegalArgumentException("El precio por pregunta no es negativo");
    }
    if (!bounds.admits(defaults)) {
      throw new IllegalArgumentException("Los valores de la organización pasan los techos");
    }
    if (!reset.fits(defaults.interactions().period())) {
      throw new IllegalArgumentException("El día del reinicio no corresponde al período");
    }
  }

  /** @param notebookEnabled si los alumnos ven el cuaderno
   * @param studentKeyAllowed si el alumno puede responder con su propia key */
  public record Switches(boolean notebookEnabled, boolean studentKeyAllowed) { }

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
