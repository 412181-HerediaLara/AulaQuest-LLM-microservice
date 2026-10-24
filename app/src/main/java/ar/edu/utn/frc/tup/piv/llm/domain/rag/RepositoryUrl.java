package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Pattern;

/** Normaliza enlaces de GitHub a un {@link RepositoryRef}. */
public final class RepositoryUrl {

  /** Propietario o repositorio válido de GitHub. */
  private static final Pattern SEGMENT = Pattern.compile("^[A-Za-z0-9_.-]+$");

  /** Host único aceptado en los enlaces de material. */
  private static final String GITHUB_HOST = "github.com";

  /** Revisión por defecto cuando el enlace no la declara. */
  private static final String HEAD = "HEAD";

  /** Índice del owner en la ruta. */
  private static final int OWNER_INDEX = 1;
  /** Índice del repositorio en la ruta. */
  private static final int REPO_INDEX = 2;
  /** Índice del tipo de enlace (`tree` o `blob`). */
  private static final int KIND_INDEX = 3;
  /** Índice de la revisión en la ruta. */
  private static final int REF_INDEX = 4;
  /** Cantidad mínima de segmentos de `/owner/repo`. */
  private static final int MIN_REPO_PARTS = 3;
  /** Cantidad mínima de segmentos de `/owner/repo/tree/ref`. */
  private static final int MIN_TREE_PARTS = 5;

  private RepositoryUrl() {
  }

  /** @param url enlace de GitHub
   * @return la referencia normalizada */
  public static RepositoryRef parse(String url) {
    if (url == null || url.isBlank()) {
      throw new IllegalArgumentException("La URL del repositorio es obligatoria");
    }
    URI uri;
    try {
      uri = new URI(url.trim());
    } catch (URISyntaxException malformed) {
      throw new IllegalArgumentException("La URL del repositorio no es válida", malformed);
    }
    if (!"https".equalsIgnoreCase(uri.getScheme())
        || uri.getHost() == null
        || !GITHUB_HOST.equalsIgnoreCase(uri.getHost())) {
      throw new IllegalArgumentException("Solo se aceptan enlaces https de github.com");
    }
    String[] parts = uri.getPath().split("/");
    if (parts.length < MIN_REPO_PARTS || parts[OWNER_INDEX].isBlank() || parts[REPO_INDEX].isBlank()) {
      throw new IllegalArgumentException("La URL debe incluir owner y repositorio");
    }
    String owner = validate(parts[OWNER_INDEX]);
    String repo = validate(parts[REPO_INDEX].replaceAll("\\.git$", ""));
    String ref = HEAD;
    String path = "";
    if (parts.length >= MIN_TREE_PARTS
        && ("tree".equals(parts[KIND_INDEX]) || "blob".equals(parts[KIND_INDEX]))) {
      ref = parts[REF_INDEX];
      path = String.join("/", java.util.Arrays.copyOfRange(parts, MIN_TREE_PARTS, parts.length));
    }
    return new RepositoryRef(owner, repo, ref, path);
  }

  /** @param ref referencia normalizada
   * @return la URL canónica para mostrar y citar */
  public static String canonical(RepositoryRef ref) {
    String base = "https://github.com/" + ref.owner() + "/" + ref.repo();
    if (ref.hasPath()) {
      return base + "/tree/" + ref.ref() + "/" + ref.path();
    }
    // Sin subdirectorio, la revisión igual va en la URL: la cita debe abrir el
    // commit indexado y no la rama por defecto.
    return HEAD.equals(ref.ref()) ? base : base + "/tree/" + ref.ref();
  }

  /** @param value segmento de owner o repo
   * @return el segmento validado
   * @throws IllegalArgumentException si contiene caracteres no permitidos */
  private static String validate(String value) {
    String candidate = value.toLowerCase(Locale.ROOT);
    if (!SEGMENT.matcher(candidate).matches() || candidate.contains("..")) {
      throw new IllegalArgumentException("El owner o el repositorio no son válidos");
    }
    return candidate;
  }
}
