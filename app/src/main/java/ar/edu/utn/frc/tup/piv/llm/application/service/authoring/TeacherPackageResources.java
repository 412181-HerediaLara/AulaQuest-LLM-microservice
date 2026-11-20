package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/** Lee los archivos del paquete del docente desde el classpath y deriva la
 * versión para pegar en un chat. La guía por etapas vive una sola vez, en
 * {@code teacher-package/guia-comun.md} (la usa también el copiloto);
 * {@code SKILL.md} guarda lo propio de la skill e incluye esa guía. La versión
 * pegable es la skill ya armada sin el encabezado, precedida por una introducción. */
final class TeacherPackageResources {
  /** Carpeta de los recursos del paquete en el classpath. */
  static final String ROOT = "/teacher-package/";
  /** Recurso del esquema v2 que se entrega dentro del paquete. */
  static final String SCHEMA = "/bundle/rubric-bundle-v2.schema.json";
  /** Archivo de la skill, fuente única de la guía. */
  static final String SKILL_FILE = "SKILL.md";
  /** Largo de la apertura del frontmatter ({@code ---} y salto). */
  private static final int FRONTMATTER_OPEN = 4;
  /** Introducción de la versión para pegar en un chat (ChatGPT u otra IA). */
  static final String PEGABLE_INTRO = """
      # Pegar en tu chat: armar la calibración de tu curso o desafío

      Pegá todo este texto en tu chat (ChatGPT, Claude u otra IA) y seguí los pasos.
      Si no tenés los archivos del paquete, seguí igual las mismas reglas: los archivos de referencia son opcionales.
      El glosario está más abajo: donde la guía dice "glosario.md", es ese glosario.

      """;

  private TeacherPackageResources() {
  }

  /** @param name nombre del recurso relativo a la carpeta del paquete
   * @return contenido en bytes UTF-8 tal cual está publicado */
  static byte[] bytes(String name) {
    return read(ROOT + name).getBytes(StandardCharsets.UTF_8);
  }

  /** @return el esquema v2 tal cual está en el recurso, byte a byte */
  static byte[] schemaBytes() {
    try (InputStream in = TeacherPackageResources.class.getResourceAsStream(SCHEMA)) {
      if (in == null) {
        throw new IllegalStateException("Falta el recurso " + SCHEMA);
      }
      return in.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** @return la guía de la skill con su frontmatter (name y description) */
  static String skill() {
    return TeacherGuide.expand(read(ROOT + SKILL_FILE));
  }

  /** @return la guía sin el frontmatter, la parte que se repite en la versión pegable */
  static String skillBody() {
    String text = skill();
    if (!text.startsWith("---\n")) {
      return text;
    }
    int end = text.indexOf("\n---\n", FRONTMATTER_OPEN);
    if (end < 0) {
      throw new IllegalStateException("El frontmatter de SKILL.md no cierra");
    }
    return text.substring(end + "\n---\n".length());
  }

  /** @param glossaryMarkdown glosario del docente, el de {@code glosario.md}
   * @return la versión para pegar: introducción, glosario y la guía */
  static String pegable(String glossaryMarkdown) {
    return PEGABLE_INTRO + glossaryMarkdown.stripTrailing() + "\n\n" + skillBody().stripLeading();
  }

  private static String read(String path) {
    try (InputStream in = TeacherPackageResources.class.getResourceAsStream(path)) {
      if (in == null) {
        throw new IllegalStateException("Falta el recurso " + path);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
