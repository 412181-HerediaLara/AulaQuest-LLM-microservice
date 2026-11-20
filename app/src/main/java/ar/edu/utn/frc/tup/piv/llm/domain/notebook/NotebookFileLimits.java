package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

/** Topes de los archivos propios de un alumno en el cuaderno de un curso.
 * @param maxFileBytes tamaño máximo de cada archivo, en bytes
 * @param maxFiles cantidad máxima de archivos, de cualquier tipo */
public record NotebookFileLimits(long maxFileBytes, int maxFiles) {
  /** Bytes de un megabyte. */
  public static final long BYTES_PER_MB = 1024L * 1024L;

  /** Exige topes positivos. */
  public NotebookFileLimits {
    if (maxFileBytes <= 0 || maxFiles <= 0) {
      throw new IllegalArgumentException("Los topes del cuaderno son positivos");
    }
  }

  /** @param stored topes guardados por el docente; un {@code null} usa el de acá
   * @return los topes que rigen */
  public NotebookFileLimits overriddenBy(Overrides stored) {
    if (stored == null) {
      return this;
    }
    return new NotebookFileLimits(stored.maxFileBytes() == null ? maxFileBytes : stored.maxFileBytes(),
        stored.maxFiles() == null ? maxFiles : stored.maxFiles());
  }

  /** @param candidate topes que pide el docente
   * @return si ninguno pasa estos techos */
  public boolean admits(Overrides candidate) {
    return (candidate.maxFileBytes() == null || candidate.maxFileBytes() <= maxFileBytes)
        && (candidate.maxFiles() == null || candidate.maxFiles() <= maxFiles);
  }

  /** @return el tamaño máximo en megabytes, redondeado hacia abajo */
  public long maxFileMb() {
    return maxFileBytes / BYTES_PER_MB;
  }

  /** Topes que fija el docente; cada uno en {@code null} deja el default.
   * @param maxFileBytes tamaño máximo de cada archivo, en bytes
   * @param maxFiles cantidad máxima de archivos */
  public record Overrides(Long maxFileBytes, Integer maxFiles) {
    /** Exige topes positivos cuando se fijan. */
    public Overrides {
      if (maxFileBytes != null && maxFileBytes <= 0 || maxFiles != null && maxFiles <= 0) {
        throw new IllegalArgumentException("Los topes del cuaderno son positivos");
      }
    }
  }
}
