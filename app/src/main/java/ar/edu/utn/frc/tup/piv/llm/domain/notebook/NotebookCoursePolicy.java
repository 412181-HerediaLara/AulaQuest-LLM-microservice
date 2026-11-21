package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

/** Todo lo que el docente puede fijar del cuaderno en su curso.
 * @param files topes de los archivos propios
 * @param interactions límite de interacciones por período */
public record NotebookCoursePolicy(NotebookFileLimits files, NotebookInteractionRule interactions) {

  /** @param stored lo que fijó el docente, o {@code null} si no fijó nada
   * @return la política que rige */
  public NotebookCoursePolicy overriddenBy(Overrides stored) {
    if (stored == null) {
      return this;
    }
    return new NotebookCoursePolicy(files.overriddenBy(stored.files()),
        interactions.overriddenBy(stored.interactions()));
  }

  /** Lo que fija el docente; cada campo en {@code null} deja el default.
   * @param files topes de archivos
   * @param interactions límite de interacciones
   * @param extras reinicio, interruptores y precio */
  public record Overrides(NotebookFileLimits.Overrides files, NotebookInteractionRule.Overrides interactions,
      NotebookCourseExtras extras) {
    /** @param filesParam topes de archivos
     * @param interactionsParam límite de interacciones */
    public Overrides(NotebookFileLimits.Overrides filesParam, NotebookInteractionRule.Overrides interactionsParam) {
      this(filesParam, interactionsParam, NotebookCourseExtras.NONE);
    }
  }
}
