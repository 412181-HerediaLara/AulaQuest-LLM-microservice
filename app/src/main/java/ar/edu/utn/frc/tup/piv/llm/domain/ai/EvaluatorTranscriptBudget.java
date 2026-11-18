package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Tope de largo de la transcripción que se le manda al evaluador. Si la
 * transcripción serializada lo supera, se conservan completos todos los turnos
 * del alumno (la evidencia de la nota) y se recortan al medio los turnos más
 * largos del tutor, con la marca {@code […recortado N caracteres…]}. Los demás
 * campos de cada turno (bloques devueltos, acciones) no se tocan. Es
 * determinístico y no depende de Spring. */
public final class EvaluatorTranscriptBudget {
  /** Tope provisorio de caracteres hasta medir producción. */
  public static final int DEFAULT_MAX_CHARS = 60_000;
  /** Señal que se agrega a la marca de revisión cuando se recortó. */
  public static final String SIGNAL = "transcript_truncated";
  /** Roles cuyos turnos pueden recortarse; un rol desconocido nunca se toca. */
  private static final Set<String> TRIMMABLE_ROLES = Set.of("tutor", "assistant", "agent");
  /** Campo del turno que trae el texto. */
  private static final String CONTENT = "content";
  /** Largo máximo que ocupa la marca de recorte. */
  private static final int MARKER_OVERHEAD = 40;
  /** Mínimo que se conserva de un turno recortado. */
  private static final int MIN_KEPT = 200;

  private EvaluatorTranscriptBudget() { }

  /** @param transcript transcripción a enviar, recortada si hizo falta
   * @param truncated si se recortó algún turno
   * @param removedChars caracteres de contenido quitados */
  public record Result(JsonNode transcript, boolean truncated, int removedChars) { }

  /** @param transcript transcripción; puede ser {@code null}
   * @param maxChars tope de caracteres de la transcripción serializada
   * @return la transcripción dentro del tope, o lo más cerca que permite
   *     conservar al alumno intacto */
  public static Result apply(JsonNode transcript, int maxChars) {
    if (maxChars <= 0) {
      throw new IllegalArgumentException("llm.evaluation.transcript.max-chars debe ser positivo");
    }
    if (transcript == null || !transcript.isArray()) {
      return new Result(transcript, false, 0);
    }
    int excess = transcript.toString().length() - maxChars;
    if (excess <= 0) {
      return new Result(transcript, false, 0);
    }
    List<Integer> lengths = trimmableLengths(transcript);
    int cap = capFor(lengths, excess);
    ArrayNode trimmed = transcript.deepCopy();
    int removed = 0;
    for (JsonNode turn : trimmed) {
      if (isTrimmable(turn)) {
        removed += trim((ObjectNode) turn, cap);
      }
    }
    return new Result(trimmed, removed > 0, removed);
  }

  /** Mayor tope por turno que, recortando todo lo que lo pasa, ahorra el
   * exceso; si ni con el mínimo alcanza, el mínimo.
   * @param lengths largos de contenido de los turnos recortables
   * @param excess caracteres que hay que ahorrar
   * @return tope de caracteres por turno */
  private static int capFor(List<Integer> lengths, int excess) {
    int low = MIN_KEPT;
    int high = lengths.stream().mapToInt(Integer::intValue).max().orElse(MIN_KEPT);
    if (saved(lengths, low) < excess) {
      return low;
    }
    while (low < high) {
      int mid = (low + high + 1) >>> 1;
      if (saved(lengths, mid) >= excess) {
        low = mid;
      } else {
        high = mid - 1;
      }
    }
    return low;
  }

  private static long saved(List<Integer> lengths, int cap) {
    long total = 0;
    for (int length : lengths) {
      total += Math.max(0, length - cap - MARKER_OVERHEAD);
    }
    return total;
  }

  private static List<Integer> trimmableLengths(JsonNode transcript) {
    List<Integer> lengths = new ArrayList<>();
    for (JsonNode turn : transcript) {
      if (isTrimmable(turn)) {
        lengths.add(turn.path(CONTENT).asText().length());
      }
    }
    return lengths;
  }

  private static boolean isTrimmable(JsonNode turn) {
    return turn.isObject()
        && turn.path(CONTENT).isTextual()
        && TRIMMABLE_ROLES.contains(turn.path("role").asText().toLowerCase(Locale.ROOT));
  }

  private static int trim(ObjectNode turn, int cap) {
    String content = turn.path(CONTENT).asText();
    if (content.length() <= cap + MARKER_OVERHEAD) {
      return 0;
    }
    int removed = content.length() - cap;
    int head = cap / 2;
    String marker = "[…recortado " + removed + " caracteres…]";
    turn.put(CONTENT, content.substring(0, head) + marker + content.substring(content.length() - (cap - head)));
    return removed;
  }
}
