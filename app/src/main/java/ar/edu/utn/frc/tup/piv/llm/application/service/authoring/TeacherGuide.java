package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Guía común del paso a paso para el paquete del docente y para el copiloto.
 * La fuente es {@code teacher-package/guia-comun.md}: un archivo con una sección
 * por tema o por etapa, cada una precedida por una línea
 * {@code <!-- seccion:nombre -->}. El paquete incluye la guía entera (sin esas
 * líneas) y el copiloto toma solo las secciones que necesita en cada turno. */
public final class TeacherGuide {
  /** Recurso de la guía común en el classpath. */
  public static final String RESOURCE = "/teacher-package/guia-comun.md";
  /** Línea de {@code SKILL.md} que se reemplaza por la guía común. */
  public static final String INCLUDE_LINE = "<!-- incluir:guia-comun.md -->\n";
  /** Línea que abre una sección. */
  private static final Pattern MARKER = Pattern.compile("<!-- seccion:(\\w+) -->\\n");
  /** Secciones en el orden del archivo, ya sin su marca. */
  private static final Map<String, String> SECTIONS = parse(read());

  private TeacherGuide() {
  }

  /** @return la guía entera, sin las marcas de sección, tal como se publica */
  public static String full() {
    return String.join("", SECTIONS.values());
  }

  /** @param name nombre de la sección, por ejemplo {@code criterios}
   * @return el texto de la sección sin marca y sin saltos al final
   * @throws IllegalArgumentException si la sección no existe */
  public static String section(String name) {
    String text = SECTIONS.get(name);
    if (text == null) {
      throw new IllegalArgumentException("La guía común no tiene la sección " + name);
    }
    return text.stripTrailing();
  }

  /** @param skillSource texto de {@code SKILL.md} con la línea de inclusión
   * @return el texto con la guía común en el lugar de esa línea */
  static String expand(String skillSource) {
    int at = skillSource.indexOf(INCLUDE_LINE);
    if (at < 0) {
      throw new IllegalStateException("SKILL.md no incluye la guía común");
    }
    return skillSource.substring(0, at) + full() + skillSource.substring(at + INCLUDE_LINE.length());
  }

  private static Map<String, String> parse(String raw) {
    Map<String, String> sections = new LinkedHashMap<>();
    Matcher marker = MARKER.matcher(raw);
    String name = null;
    int start = 0;
    while (marker.find()) {
      if (name != null) {
        sections.put(name, raw.substring(start, marker.start()));
      }
      name = marker.group(1);
      start = marker.end();
    }
    if (name == null) {
      throw new IllegalStateException("La guía común no tiene secciones");
    }
    sections.put(name, raw.substring(start));
    return Collections.unmodifiableMap(sections);
  }

  private static String read() {
    try (InputStream in = TeacherGuide.class.getResourceAsStream(RESOURCE)) {
      if (in == null) {
        throw new IllegalStateException("Falta el recurso " + RESOURCE);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
