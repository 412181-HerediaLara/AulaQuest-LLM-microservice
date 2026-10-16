package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import java.util.List;
import java.util.stream.Collectors;

/** Síntesis extractiva del modo SIN IA (LLM-EP09-H10, tarea T11): arma la
 * respuesta por plantilla concatenando los extractos de mayor score, sin
 * generar texto ni invocar al modelo (cero alucinación por construcción). La
 * cita es verbatim {@code documento · página}; la sección no se cita. */
public final class ExtractiveAnswerSynthesizer {

  /** Nombre mostrado cuando el fragmento no trae nombre de documento. */
  private static final String FALLBACK_DOCUMENT_NAME = "Documento";

  /** Longitud máxima del extracto por fragmento. */
  private static final int SNIPPET_LENGTH = 180;

  /** Cantidad máxima de fragmentos citados en la respuesta. */
  private static final int MAX_SNIPPETS = 4;

  /** Cabecera de la respuesta extractiva. */
  private static final String HEADER = "Según el material seleccionado:";

  private ExtractiveAnswerSynthesizer() { }

  /** @param evidence fragmentos que respaldan la respuesta, de mayor a menor score
   * @return la respuesta extractiva con citas {@code documento · página}, o un
   *     texto vacío si no hay evidencia */
  public static String synthesize(List<DocumentChunk> evidence) {
    if (evidence == null || evidence.isEmpty()) {
      return "";
    }
    String bullets =
        evidence.stream()
            .limit(MAX_SNIPPETS)
            .map(ExtractiveAnswerSynthesizer::line)
            .collect(Collectors.joining("\n"));
    return HEADER + "\n\n" + bullets;
  }

  private static String line(DocumentChunk chunk) {
    String document =
        chunk.documentName() != null && !chunk.documentName().isBlank()
            ? chunk.documentName()
            : FALLBACK_DOCUMENT_NAME;
    return "- \""
        + truncate(chunk.contentText())
        + "\" — "
        + document
        + " · pág. "
        + chunk.pageNumber();
  }

  private static String truncate(String text) {
    if (text == null) {
      return "";
    }
    String singleLine = text.replaceAll("\\s+", " ").trim();
    return singleLine.length() <= SNIPPET_LENGTH
        ? singleLine
        : singleLine.substring(0, SNIPPET_LENGTH) + "...";
  }
}
