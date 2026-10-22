package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/** Plantillas fijas del asistente en {@code prompts/evaluator-authoring/}. El
 * texto del docente nunca se mezcla con ellas: va aparte, delimitado. */
final class AuthoringPrompts {
  /** Carpeta de las plantillas en el classpath. */
  private static final String FOLDER = "prompts/evaluator-authoring/";

  private AuthoringPrompts() {
  }

  /** @param file nombre de la plantilla
   * @return su contenido */
  static String load(String file) {
    try (InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(FOLDER + file)) {
      if (in == null) {
        throw new IllegalStateException("Falta la plantilla " + file);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Envuelve un dato entre etiquetas y quita cualquier cierre falso adentro.
   * @param tag nombre de la etiqueta
   * @param value dato del docente
   * @return el dato delimitado */
  static String delimit(String tag, String value) {
    String close = "</" + tag + ">";
    String safe = value == null ? "" : value.replace(close, "").replace("<" + tag + ">", "");
    return "<" + tag + ">\n" + safe + "\n" + close + "\n";
  }
}
