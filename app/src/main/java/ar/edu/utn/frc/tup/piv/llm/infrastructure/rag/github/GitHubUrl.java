package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.github;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryRef;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Pattern;

/** Normaliza los enlaces de GitHub aceptados a un {@link RepositoryRef}.
 * Solo acepta `github.com`; el host de la API es configuración, no entrada. */
public final class GitHubUrl {

  /** Propietario o repositorio válido de GitHub. */
  private static final Pattern SEGMENT = Pattern.compile("^[A-Za-z0-9_.-]+$");

  /** Host único aceptado en los enlaces de material. */
  private static final String GITHUB_HOST = "github.com";

  private GitHubUrl() {
  }

  /** @param url enlace copiado de GitHub
   * @return la referencia normalizada
   * @throws IllegalArgumentException si el enlace no es de GitHub o no tiene owner/repo */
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
    if (parts.length < 3 || parts[1].isBlank() || parts[2].isBlank()) {
      throw new IllegalArgumentException("La URL debe incluir owner y repositorio");
    }
    String owner = validate(parts[1]);
    String repo = validate(parts[2].replaceAll("\\.git$", ""));
    String ref = "HEAD";
    String path = "";
    if (parts.length >= 5 && ("tree".equals(parts[3]) || "blob".equals(parts[3]))) {
      ref = parts[4];
      path = String.join("/", java.util.Arrays.copyOfRange(parts, 5, parts.length));
    }
    return new RepositoryRef(owner, repo, ref, path);
  }

  /** @param ref referencia normalizada
   * @return la URL canónica para mostrar y citar */
  public static String canonical(RepositoryRef ref) {
    String base = "https://github.com/" + ref.owner() + "/" + ref.repo();
    if ("HEAD".equals(ref.ref())) {
      return ref.hasPath() ? base + "/tree/HEAD/" + ref.path() : base;
    }
    return ref.hasPath() ? base + "/tree/" + ref.ref() + "/" + ref.path() : base;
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
