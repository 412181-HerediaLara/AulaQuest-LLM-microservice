package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Referencia canónica a un repositorio de GitHub y, opcionalmente, a un
 * subdirectorio y a una revisión concreta.
 * @param owner propietario del repositorio
 * @param repo nombre del repositorio
 * @param ref rama, tag o commit SHA
 * @param path subdirectorio relativo a la raíz; vacío para el repo completo */
public record RepositoryRef(String owner, String repo, String ref, String path) {

  /** Constructor defensivo: owner, repo y ref son obligatorios y la ruta se
   * normaliza sin barras iniciales ni finales.
   * @param ownerParam propietario del repositorio
   * @param repoParam nombre del repositorio
   * @param refParam rama, tag o commit SHA
   * @param pathParam subdirectorio, o {@code null} */
  public RepositoryRef {
    owner = requireText(owner, "owner");
    repo = requireText(repo, "repo");
    ref = requireText(ref, "ref");
    path = normalizePath(path);
  }

  /** @return {@code true} si la referencia apunta a un subdirectorio */
  public boolean hasPath() {
    return !path.isEmpty();
  }

  /** @param value texto a validar
   * @param field nombre del campo para el mensaje
   * @return el texto sin espacios extremos
   * @throws IllegalArgumentException si el texto es nulo o vacío */
  private static String requireText(String value, String field) {
    if (value == null) {
      throw new IllegalArgumentException(field + " es obligatorio");
    }
    String trimmed = value.trim();
    if (trimmed.isEmpty()) {
      throw new IllegalArgumentException(field + " es obligatorio");
    }
    return trimmed;
  }

  /** @param value ruta a normalizar
   * @return la ruta sin barras iniciales ni finales, o cadena vacía */
  private static String normalizePath(String value) {
    if (value == null) {
      return "";
    }
    String trimmed = value.trim();
    while (trimmed.startsWith("/")) {
      trimmed = trimmed.substring(1);
    }
    while (trimmed.endsWith("/")) {
      trimmed = trimmed.substring(0, trimmed.length() - 1);
    }
    return trimmed;
  }
}
