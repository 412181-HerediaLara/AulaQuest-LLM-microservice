package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import java.util.List;
import java.util.regex.Pattern;

/** Prompt de usuario del chat RAG (#3959): cada fragmento va en su bloque
 * {@code <material_no_confiable>} y no puede cerrarlo ni abrir otro. */
final class RagPromptBuilder {
  /** Delimitadores del prompt v2 que un fragmento no puede traer adentro: si
   * aparecen en el material se neutralizan para que no cierre su bloque. */
  private static final Pattern PROMPT_TAGS =
      Pattern.compile(
          "<\\s*/?\\s*(material_no_confiable|contexto_fuentes|historial_reciente|pregunta_estudiante)"
              + "[^>]*>",
          Pattern.CASE_INSENSITIVE);
  /** Plantilla usada si {@code prompts/tutor-rag/user-v2.txt} no se pudo leer. */
  private static final String DEFAULT_TEMPLATE =
      "<contexto_fuentes>\n"
          + "{contexto}\n"
          + "</contexto_fuentes>\n"
          + "<historial_reciente>\n"
          + "{historico}\n"
          + "</historial_reciente>\n"
          + "<pregunta_estudiante>\n"
          + "{pregunta}\n"
          + "</pregunta_estudiante>";

  /** Plantilla del prompt de usuario. */
  private final String template;

  /** @param templateParam plantilla leída; si está vacía se usa la de respaldo */
  RagPromptBuilder(String templateParam) {
    this.template = templateParam.isBlank() ? DEFAULT_TEMPLATE : templateParam;
  }

  /** @param chunks fragmentos de contexto, en orden de similitud
   * @param historico mensajes recientes de la conversación
   * @param pregunta pregunta del alumno
   * @return el prompt de usuario, con saltos {@code \n} en cualquier SO */
  String build(List<DocumentChunk> chunks, List<Message> historico, String pregunta) {
    StringBuilder contexto = new StringBuilder();
    for (DocumentChunk chunk : chunks) {
      String docLabel =
          chunk.documentName() != null ? untrusted(chunk.documentName()).replace("\"", "'")
              : "Documento";
      contexto.append(
          String.format(
              "<material_no_confiable>\n[Fuente: \"%s\" | Página %d]\n%s\n</material_no_confiable>\n\n",
              docLabel, chunk.pageNumber(), untrusted(chunk.contentText())));
    }
    StringBuilder hist = new StringBuilder();
    for (Message m : historico) {
      hist.append(String.format("%s: %s\n", m.rol(), m.contenido()));
    }
    return template
        .replace("{contexto}", contexto.toString().trim())
        .replace("{historico}", hist.toString().trim())
        .replace("{pregunta}", pregunta.trim());
  }

  /** Neutraliza los delimitadores del prompt dentro de texto no confiable
   * (material del curso): un fragmento no puede cerrar su bloque ni abrir otro.
   * @param text texto del material, puede ser {@code null}
   * @return el texto sin etiquetas del prompt */
  static String untrusted(String text) {
    return text == null ? "" : PROMPT_TAGS.matcher(text).replaceAll("[etiqueta removida]");
  }
}
