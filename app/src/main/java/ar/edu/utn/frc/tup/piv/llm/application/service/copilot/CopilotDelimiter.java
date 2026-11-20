package ar.edu.utn.frc.tup.piv.llm.application.service.copilot;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.UntrustedText;
import java.util.regex.Pattern;

/**
 * Delimita un dato no confiable para el prompt del copiloto
 * (copiloto-prompt-v1.md §2). Primero aplica {@link UntrustedText#neutralize},
 * que solo conoce las etiquetas del tutor, y después neutraliza las etiquetas
 * propias del copiloto. Así un texto del docente, un material o un enunciado no
 * puede cerrar un bloque ni abrir otro. Es la única fuente de esta lista:
 * contexto y prompt la usan.
 */
public final class CopilotDelimiter {

  /** Etiquetas del copiloto, incluida la del error de validación. */
  private static final Pattern COPILOT_TAGS = Pattern.compile(
      "<(\\s*/?\\s*(?:contexto_curso|rubrica_vigente|enunciado_desafio|etapa|borrador|historial"
          + "|mensaje_docente|foco|error_validacion|catalogo_skills|guia_estilo)\\b)",
      Pattern.CASE_INSENSITIVE);

  private CopilotDelimiter() {
  }

  /**
   * @param text dato a neutralizar; puede ser null
   * @return el dato sin etiquetas propias del tutor ni del copiloto
   */
  public static String neutralize(String text) {
    if (text == null) {
      return "";
    }
    return COPILOT_TAGS.matcher(UntrustedText.neutralize(text)).replaceAll("‹$1");
  }

  /**
   * @param tag nombre de la etiqueta del bloque
   * @param body contenido del bloque, dato no confiable
   * @return el bloque completo entre la etiqueta y su cierre
   */
  public static String block(String tag, String body) {
    return "<" + tag + ">\n" + neutralize(body) + "\n</" + tag + ">";
  }
}
