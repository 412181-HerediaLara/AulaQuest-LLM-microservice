package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.Locale;

/** Familia de un modelo: su línea, el prefijo del identificador antes del primer
 * guion o dígito ({@code deepseek-v4.1-flash} es de {@code deepseek},
 * {@code gpt-6-luna} de {@code gpt}, {@code qwen3.8-flash} de {@code qwen}). Dos
 * modelos de la misma línea se parecen en sus errores, así que un segundo
 * evaluador de la familia del principal aporta menos como contraste. */
public final class ModelFamily {
  private ModelFamily() { }

  /** @param modelId identificador del modelo en el proveedor, con o sin el
   *     prefijo del proveedor ({@code openai/gpt-6})
   * @return la línea en minúsculas; vacía si no hay identificador */
  public static String lineOf(String modelId) {
    if (modelId == null || modelId.isBlank()) {
      return "";
    }
    String id = modelId.trim().toLowerCase(Locale.ROOT);
    id = id.substring(id.lastIndexOf('/') + 1);
    int end = 0;
    while (end < id.length() && Character.isLetter(id.charAt(end))) {
      end++;
    }
    return id.substring(0, end);
  }

  /** @param first un modelo
   * @param second otro modelo
   * @return si son de la misma línea (con una línea vacía no hay familia) */
  public static boolean same(String first, String second) {
    String line = lineOf(first);
    return !line.isEmpty() && line.equals(lineOf(second));
  }
}
