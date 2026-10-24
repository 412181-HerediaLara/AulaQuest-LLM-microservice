package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Archivo detectado dentro de un repositorio, con su metadata de Git.
 * @param path ruta relativa a la raíz del repositorio
 * @param blobSha SHA del blob en Git
 * @param mediaType tipo MIME decidido por extensión
 * @param sizeBytes tamaño declarado por la API, en bytes
 * @param exclusionReason motivo por el que no se indexa, o {@code null} */
public record RepositoryFile(
    String path, String blobSha, String mediaType, long sizeBytes, String exclusionReason) {

  /** Constructor defensivo: la ruta es obligatoria.
   * @param path ruta relativa
   * @param blobSha SHA del blob
   * @param mediaType tipo MIME
   * @param sizeBytes tamaño en bytes
   * @param exclusionReason motivo de exclusión, o {@code null} */
  public RepositoryFile {
    if (path == null || path.isBlank()) {
      throw new IllegalArgumentException("La ruta del archivo es obligatoria");
    }
  }

  /** @return {@code true} si el archivo se debe indexar */
  public boolean indexed() {
    return exclusionReason == null;
  }
}
