package ar.edu.utn.frc.tup.piv.llm.application.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Service;

/** Términos de uso de datos que el docente acepta al activar su key en un curso
 * (decisión 10). El texto vive como recurso versionado
 * ({@code terms/personal-key/vN.md}): cambiarlo es agregar una versión nueva, y
 * las activaciones existentes siguen con la que aceptaron. Rige la versión
 * configurada en {@code llm.personal-key.terms.version} o, sin configurar, la
 * mayor que haya. */
@Service
public class PersonalKeyTerms {
  /** Dónde viven las versiones, una por archivo. */
  private static final String DEFAULT_PATTERN = "classpath*:terms/personal-key/v*.md";
  /** Nombre de un archivo de versión: {@code v1.md}. */
  private static final Pattern FILE = Pattern.compile("v(\\d+)\\.md");

  /** Versión configurada, o vacía para la mayor disponible. */
  private final String configured;
  /** Patrón del classpath donde se buscan las versiones. */
  private final String pattern;
  /** Versión vigente ya leída; no cambia mientras el servicio vive. */
  private volatile Terms loaded;

  /** @param configuredParam versión vigente configurada, vacía para la mayor */
  @Autowired
  public PersonalKeyTerms(@Value("${llm.personal-key.terms.version:}") String configuredParam) {
    this(configuredParam, DEFAULT_PATTERN);
  }

  PersonalKeyTerms(String configuredParam, String patternParam) {
    this.configured = configuredParam == null ? "" : configuredParam.trim();
    this.pattern = patternParam;
  }

  /** @return la versión vigente con su texto
    * @throws IllegalStateException si no hay términos publicados: sin ellos no
    *   se
   *     puede activar ninguna key personal */
  public Terms current() {
    Terms found = loaded;
    if (found == null) {
      found = load();
      loaded = found;
    }
    return found;
  }

  /** @param version versión que el docente dice haber aceptado
   * @return si es exactamente la vigente */
  public boolean isCurrent(String version) {
    return version != null && current().version().equals(version.trim());
  }

  private Terms load() {
    Map<Integer, Resource> versions = new HashMap<>();
    try {
      for (Resource resource : new PathMatchingResourcePatternResolver().getResources(pattern)) {
        Matcher match = FILE.matcher(String.valueOf(resource.getFilename()));
        if (match.matches()) {
          versions.putIfAbsent(Integer.parseInt(match.group(1)), resource);
        }
      }
      var chosen = configured.isEmpty()
          ? versions.entrySet().stream().max(Map.Entry.comparingByKey(Comparator.naturalOrder()))
          : versions.entrySet().stream().filter(e -> ("v" + e.getKey()).equals(configured)).findFirst();
      var entry = chosen.orElseThrow(() -> new IllegalStateException(
          "No hay términos de uso de la key personal publicados"
              + (configured.isEmpty() ? "" : " para la versión " + configured)));
      return new Terms("v" + entry.getKey(), entry.getValue().getContentAsString(StandardCharsets.UTF_8));
    } catch (IOException unreadable) {
      throw new UncheckedIOException(unreadable);
    }
  }

  /** @param version versión, por ejemplo {@code v1}
   * @param text texto de los términos */
  public record Terms(String version, String text) { }
}
