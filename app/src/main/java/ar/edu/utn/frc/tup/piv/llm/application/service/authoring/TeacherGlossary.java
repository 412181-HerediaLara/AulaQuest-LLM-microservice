package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Glosario único del docente, en español, inglés y portugués.
 * La fuente es {@code teacher-glossary/glossary.json}: de ahí salen la API
 * del wizard, el {@code glosario.md} del paquete y el texto para pegar.
 * Sumar un término es agregar un objeto al JSON: ningún código lo nombra. */
@Component
public class TeacherGlossary {
  /** Recurso del glosario en el classpath. */
  public static final String RESOURCE = "/teacher-glossary/glossary.json";
  /** Idioma por defecto del paquete y de la API. */
  public static final String DEFAULT_LANGUAGE = "es";
  /** Idiomas que tiene que traer cada término. */
  public static final Set<String> LANGUAGES = Set.of("es", "en", "pt");
  /** Encabezado del glosario en Markdown. */
  private static final String MARKDOWN_HEADER = """
      # Glosario del docente

      Estas son las explicaciones oficiales de cada concepto. Usalas tal cual, sin inventar
      definiciones: la "breve" es de un renglón; la "ampliada" explica qué es, por qué importa,
      un ejemplo y qué pasa si el docente no lo decide.
      """;

  /** Versión del recurso. */
  private final int version;
  /** Términos por idioma, en el orden del recurso. */
  private final Map<String, List<Term>> byLanguage;

  /** Lee y valida el recurso: si falta algo, la aplicación no arranca.
   * @param mapper lector de JSON */
  public TeacherGlossary(ObjectMapper mapper) {
    JsonNode root = read(mapper);
    this.version = root.path("version").asInt();
    Map<String, List<Term>> parsed = new LinkedHashMap<>();
    LANGUAGES.forEach(lang -> parsed.put(lang, new ArrayList<>()));
    for (JsonNode term : root.path("terms")) {
      String id = text(term, "id", "término sin id");
      parsed.forEach((lang, terms) -> terms.add(termOf(id, lang, term.path(lang))));
    }
    this.byLanguage = Map.copyOf(parsed);
  }

  /** @param lang idioma pedido (es, en o pt); nulo o vacío es español
   * @return los términos en ese idioma, o vacío si el idioma no existe */
  public Optional<Entries> entries(String lang) {
    String key = lang == null || lang.isBlank() ? DEFAULT_LANGUAGE : lang.strip().toLowerCase(Locale.ROOT);
    return Optional.ofNullable(byLanguage.get(key)).map(terms -> new Entries(key, version, List.copyOf(terms)));
  }

  /** @return el glosario en español como Markdown, el de {@code glosario.md} */
  public String markdown() {
    List<String> parts = new ArrayList<>();
    parts.add(MARKDOWN_HEADER);
    for (Term term : byLanguage.get(DEFAULT_LANGUAGE)) {
      parts.add("## " + term.name() + "\n\n**Breve:** " + term.brief() + "\n\n**Ampliada:**\n\n"
          + term.extended().replace("\n", "\n\n") + "\n");
    }
    return String.join("\n", parts);
  }

  /** Un término en un idioma.
   * @param id identificador estable, igual en todos los idiomas
   * @param name nombre en lenguaje docente
   * @param brief explicación de un renglón
   * @param extended qué es, por qué importa, un ejemplo y qué pasa si no se decide */
  public record Term(String id, String name, String brief, String extended) { }

  /** El glosario completo en un idioma.
   * @param lang idioma de los textos
   * @param version versión del recurso
   * @param terms términos en el orden del recurso */
  public record Entries(String lang, int version, List<Term> terms) { }

  private static Term termOf(String id, String lang, JsonNode node) {
    String where = id + "/" + lang;
    return new Term(id, text(node, "name", where), text(node, "brief", where), text(node, "extended", where));
  }

  private static String text(JsonNode node, String field, String where) {
    String value = node.path(field).asText("");
    if (value.isBlank()) {
      throw new IllegalStateException("Glosario incompleto: falta " + field + " en " + where);
    }
    return value;
  }

  private static JsonNode read(ObjectMapper mapper) {
    try (InputStream in = TeacherGlossary.class.getResourceAsStream(RESOURCE)) {
      if (in == null) {
        throw new IllegalStateException("Falta el recurso " + RESOURCE);
      }
      return mapper.readTree(in);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
