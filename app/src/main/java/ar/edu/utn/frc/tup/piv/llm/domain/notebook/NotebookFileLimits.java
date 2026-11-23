package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

/** Topes de las fuentes propias de un alumno en el cuaderno de un curso: los
 * archivos por un lado y los links, videos y notas por el otro.
 * @param maxFileBytes tamaño máximo de cada archivo, en bytes
 * @param maxFiles cantidad máxima de archivos, de cualquier tipo
 * @param maxLinksAndNotes cantidad máxima de links, videos y notas */
public record NotebookFileLimits(long maxFileBytes, int maxFiles, int maxLinksAndNotes) {
  /** Bytes de un megabyte. */
  public static final long BYTES_PER_MB = 1024L * 1024L;
  /** Links y notas por alumno del servicio (llm.agent.notebook.max-own-sources). */
  public static final int DEFAULT_LINKS_AND_NOTES = 10;

  /** Exige topes positivos. */
  public NotebookFileLimits {
    if (maxFileBytes <= 0 || maxFiles <= 0 || maxLinksAndNotes <= 0) {
      throw new IllegalArgumentException("Los topes del cuaderno son positivos");
    }
  }

  /** Con el tope de links y notas del servicio.
   * @param maxFileBytesParam tamaño máximo de cada archivo, en bytes
   * @param maxFilesParam cantidad máxima de archivos */
  public NotebookFileLimits(long maxFileBytesParam, int maxFilesParam) {
    this(maxFileBytesParam, maxFilesParam, DEFAULT_LINKS_AND_NOTES);
  }

  /** @param stored topes guardados por el docente; un {@code null} usa el de acá
   * @return los topes que rigen */
  public NotebookFileLimits overriddenBy(Overrides stored) {
    if (stored == null) {
      return this;
    }
    return new NotebookFileLimits(stored.maxFileBytes() == null ? maxFileBytes : stored.maxFileBytes(),
        stored.maxFiles() == null ? maxFiles : stored.maxFiles(),
        stored.maxLinksAndNotes() == null ? maxLinksAndNotes : stored.maxLinksAndNotes());
  }

  /** @param candidate topes que pide el docente
   * @return si ninguno pasa estos techos */
  public boolean admits(Overrides candidate) {
    return (candidate.maxFileBytes() == null || candidate.maxFileBytes() <= maxFileBytes)
        && (candidate.maxFiles() == null || candidate.maxFiles() <= maxFiles)
        && (candidate.maxLinksAndNotes() == null || candidate.maxLinksAndNotes() <= maxLinksAndNotes);
  }

  /** @return el tamaño máximo en megabytes, redondeado hacia abajo */
  public long maxFileMb() {
    return maxFileBytes / BYTES_PER_MB;
  }

  /** @param bytes tamaño máximo de cada archivo, en bytes
   * @return los mismos topes con otro tamaño máximo */
  public NotebookFileLimits withMaxFileBytes(long bytes) {
    return new NotebookFileLimits(bytes, maxFiles, maxLinksAndNotes);
  }

  /** @param files cantidad máxima de archivos
   * @return los mismos topes con otra cantidad de archivos */
  public NotebookFileLimits withMaxFiles(int files) {
    return new NotebookFileLimits(maxFileBytes, files, maxLinksAndNotes);
  }

  /** Topes que fija el docente; cada uno en {@code null} deja el default.
   * @param maxFileBytes tamaño máximo de cada archivo, en bytes
   * @param maxFiles cantidad máxima de archivos
   * @param maxLinksAndNotes cantidad máxima de links, videos y notas */
  public record Overrides(Long maxFileBytes, Integer maxFiles, Integer maxLinksAndNotes) {
    /** Exige topes positivos cuando se fijan. */
    public Overrides {
      if (maxFileBytes != null && maxFileBytes <= 0 || maxFiles != null && maxFiles <= 0
          || maxLinksAndNotes != null && maxLinksAndNotes <= 0) {
        throw new IllegalArgumentException("Los topes del cuaderno son positivos");
      }
    }

    /** Sin tope propio de links y notas.
     * @param maxFileBytesParam tamaño máximo de cada archivo, en bytes
     * @param maxFilesParam cantidad máxima de archivos */
    public Overrides(Long maxFileBytesParam, Integer maxFilesParam) {
      this(maxFileBytesParam, maxFilesParam, null);
    }
  }
}
