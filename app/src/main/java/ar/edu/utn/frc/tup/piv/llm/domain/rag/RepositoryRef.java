package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.regex.Pattern;

/** Referencia canónica a un repositorio de GitHub y, opcionalmente, a un
 * subdirectorio y a una revisión concreta.
 * @param owner propietario del repositorio
 * @param repo nombre del repositorio
 * @param ref rama, tag o commit SHA
 * @param path subdirectorio relativo a la raíz; vacío para el repo completo */
public record RepositoryRef(String owner, String repo, String ref, String path) {

  /** Caracteres admitidos en owner y repo. */
  private static final Pattern REPOSITORY_SEGMENT = Pattern.compile("^[A-Za-z0-9_.-]+$");

  /** Caracteres admitidos en una revisión. */
  private static final Pattern REF = Pattern.compile("^[A-Za-z0-9._/-]+$");

  /** Constructor defensivo: valida segmentos y normaliza la ruta.
   * @param owner propietario del repositorio
   * @param repo nombre del repositorio
   * @param ref rama, tag o commit SHA
   * @param path subdirectorio, o {@code null} */
  public RepositoryRef {
    owner = requireText(owner, "owner");
    repo = requireText(repo, "repo");
    ref = requireText(ref, "ref");
    if (!REPOSITORY_SEGMENT.matcher(owner).matches()
        || !REPOSITORY_SEGMENT.matcher(repo).matches()
        || owner.contains("..") || repo.contains("..")) {
      throw new IllegalArgumentException("owner o repo tienen caracteres inválidos");
    }
    if (!REF.matcher(ref).matches() || ref.contains("..")
        || ref.startsWith("/") || ref.endsWith("/")) {
      throw new IllegalArgumentException("ref tiene caracteres inválidos");
    }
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
   * @return la ruta sin barras iniciales ni finales
   * @throws IllegalArgumentException si la ruta escapa del repositorio */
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
    if (trimmed.contains("..") || trimmed.contains("\\")) {
      throw new IllegalArgumentException("La ruta del repositorio no es válida");
    }
    return trimmed;
  }
}
