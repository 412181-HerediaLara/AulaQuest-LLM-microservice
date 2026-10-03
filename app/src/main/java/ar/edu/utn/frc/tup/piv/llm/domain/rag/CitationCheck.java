package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Citas que el modelo escribe por su cuenta dentro del texto de la respuesta
 * (LLM-EP09-H04, #3958). La lista de fuentes de la respuesta sale siempre de la
 * búsqueda y no la puede alterar el modelo; pero el texto libre puede mencionar
 * "[Fuente: "X" | Página N]" (el mismo formato con el que recibe el contexto),
 * y una página que no estaba entre los fragmentos recuperados es una cita
 * inventada. Solo se reconoce ese formato explícito: una mención vaga
 * ("según el apunte") no es verificable y no se marca. */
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
    List<Citation> invalid = new ArrayList<>();
    Matcher matcher = CITATION.matcher(answer);
    while (matcher.find()) {
      Citation cited = new Citation(matcher.group(1), Integer.parseInt(matcher.group(2)));
      if (!valid.contains(cited.normalized())) {
        invalid.add(cited);
      }
    }
    return List.copyOf(invalid);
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
