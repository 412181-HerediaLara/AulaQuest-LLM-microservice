package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Citas que el modelo escribe en el texto de la respuesta (#3958). Las fuentes
 * de la respuesta salen de la búsqueda, pero el texto libre puede mencionar
 * "[Fuente: "X" | Página N]" (el formato del contexto): una página que no
 * estaba entre los fragmentos recuperados es una cita inventada. Solo se
 * reconoce ese formato; una mención vaga ("según el apunte") no se marca. */
public final class CitationCheck {
  /** Formato de cita del contexto: {@code [Fuente: "nombre" | Página N]}. */
  private static final Pattern CITATION =
      Pattern.compile(
          "\\[\\s*fuente:\\s*\"([^\"]+)\"\\s*\\|\\s*p(?:á|a)gina\\s*(\\d+)\\s*]",
          Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

  private CitationCheck() { }

  /** @param answer texto generado por el modelo; {@code null} equivale a vacío
   * @param evidence fragmentos que se le dieron como contexto
   * @return las citas explícitas que no corresponden a ningún fragmento de la
   *     evidencia (vacía si todas son válidas o si no hay citas) */
  public static List<Citation> invalidCitations(String answer, List<DocumentChunk> evidence) {
    if (answer == null || answer.isBlank()) {
      return List.of();
    }
    Set<Citation> valid =
        evidence.stream()
            .map(chunk -> new Citation(chunk.documentName(), chunk.pageNumber()))
            .map(Citation::normalized)
            .collect(Collectors.toSet());
    return CITATION.matcher(answer).results()
        .map(match -> new Citation(match.group(1), Integer.parseInt(match.group(2))))
        .filter(cited -> !valid.contains(cited.normalized()))
        .toList();
  }

  /** @param documentName nombre del documento citado
   * @param pageNumber página citada */
  public record Citation(String documentName, int pageNumber) {
    private Citation normalized() {
      String name = documentName == null ? "" : documentName.strip().toLowerCase(Locale.ROOT);
      return new Citation(name, pageNumber);
    }
  }
}
