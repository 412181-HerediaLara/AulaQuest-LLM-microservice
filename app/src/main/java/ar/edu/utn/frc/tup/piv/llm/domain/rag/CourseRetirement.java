package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Resultado de retirar todo el material de un curso (#3985).
 * @param cancelledJobs trabajos de ingesta descartados
 * @param retiredVersions versiones retiradas */
public record CourseRetirement(int cancelledJobs, int retiredVersions) {
  /** Valida que los conteos no sean negativos. */
  public CourseRetirement {
    if (cancelledJobs < 0 || retiredVersions < 0) {
      throw new IllegalArgumentException("Los conteos del retiro no pueden ser negativos");
    }
  }

  /** @return {@code true} si el curso no tenía nada que retirar */
  public boolean nothingToRetire() {
    return cancelledJobs == 0 && retiredVersions == 0;
  }
}
