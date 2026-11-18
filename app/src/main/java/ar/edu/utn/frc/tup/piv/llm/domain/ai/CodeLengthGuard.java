package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.List;

/** Guardarraíl de salida para respuestas que pueden llevar fragmentos de
 * código pero no programas completos: si los bloques de código de la
 * respuesta suman más líneas que el tope, se ocultan todos y queda la
 * explicación. Sumar evita que un programa se reparta en varios bloques. */
public final class CodeLengthGuard {
  /** Líneas de código que una respuesta puede llevar entre todos sus bloques. */
  public static final int DEFAULT_MAX_LINES = 12;

  /** Tope de líneas de código de la respuesta. */
  private final int maxLines;

  /** Guardarraíl con el tope por defecto. */
  public CodeLengthGuard() {
    this(DEFAULT_MAX_LINES);
  }

  /** @param maxLinesParam líneas de código que puede llevar la respuesta (>= 0) */
  public CodeLengthGuard(int maxLinesParam) {
    if (maxLinesParam < 0) {
      throw new IllegalArgumentException("El tope de líneas debe ser >= 0: " + maxLinesParam);
    }
    this.maxLines = maxLinesParam;
  }

  /** @param response respuesta del modelo, puede ser {@code null}
   * @return {@code true} si sus bloques de código superan el tope */
  public boolean exceeds(String response) {
    return FencedCode.blocks(response).stream().mapToInt(FencedCode.Block::lines).sum() > maxLines;
  }

  /** @param response respuesta del modelo, puede ser {@code null}
   * @param marker texto que queda en lugar de cada bloque oculto
   * @return la respuesta sin sus bloques de código si superan el tope, o la misma */
  public String hide(String response, String marker) {
    if (!exceeds(response)) {
      return response;
    }
    List<FencedCode.Block> blocks = FencedCode.blocks(response);
    StringBuilder out = new StringBuilder(response.length());
    int cursor = 0;
    for (FencedCode.Block block : blocks) {
      out.append(response, cursor, block.start()).append(marker);
      cursor = block.end();
    }
    return out.append(response.substring(cursor)).toString();
  }
}
