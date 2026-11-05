package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Un caso propuesto por la IA, en borrador hasta que el docente lo cargue.
 * @param targetLevel ancla que busca cubrir: LOW, MEDIUM o HIGH
 * @param transcript conversación alumno↔tutor
 * @param referenceScores nota sugerida por dimensión, de 0 a 100
 * @param scoreJustifications por qué cada nota, por dimensión */
public record ProposedGoldenCase(String targetLevel, List<Turn> transcript, Map<String, Integer> referenceScores,
    Map<String, String> scoreJustifications) {
  /** Niveles que se rotan entre los casos. */
  public static final List<String> LEVELS = List.of("LOW", "MEDIUM", "HIGH");
  /** Turnos mínimos y máximos de una conversación. */
  private static final int MIN_TURNS = 2;
  /** Turnos máximos de una conversación. */
  private static final int MAX_TURNS = 12;
  /** Largo máximo de un turno o una justificación. */
  private static final int MAX_TEXT = 2000;
  /** Largo máximo del texto de un turno. */
  private static final int MAX_TURN_TEXT = 300;
  /** Nota máxima. */
  private static final int MAX_SCORE = 100;

  /** Valida la forma; las claves se comparan con {@link #requireKeys}. */
  public ProposedGoldenCase {
    if (transcript == null || transcript.size() < MIN_TURNS || transcript.size() > MAX_TURNS) {
      throw new InvalidAuthoringOutputException("transcript must have 2 to 12 turns");
    }
    transcript = List.copyOf(transcript);
    if (transcript.stream().noneMatch(t -> "STUDENT".equals(t.role()))
        || transcript.stream().noneMatch(t -> "TUTOR".equals(t.role()))) {
      throw new InvalidAuthoringOutputException("transcript needs a STUDENT and a TUTOR turn");
    }
    Map<String, Integer> scores = referenceScores == null ? Map.of() : referenceScores;
    Map<String, String> reasons = scoreJustifications == null ? Map.of() : scoreJustifications;
    if (scores.values().stream().anyMatch(s -> s == null || s < 0 || s > MAX_SCORE)) {
      throw new InvalidAuthoringOutputException("reference_scores must be integers between 0 and 100");
    }
    if (reasons.values().stream().anyMatch(j -> j == null || j.isBlank() || j.length() > MAX_TEXT)) {
      throw new InvalidAuthoringOutputException("each justification must have 1 to 2000 characters");
    }
    referenceScores = Map.copyOf(scores);
    scoreJustifications = Map.copyOf(reasons);
  }

  /** @param keys claves pedidas
   * @return el mismo caso, si nota y justifica exactamente esas claves */
  public ProposedGoldenCase requireKeys(List<String> keys) {
    Set<String> expected = Set.copyOf(keys);
    if (!referenceScores.keySet().equals(expected) || !scoreJustifications.keySet().equals(expected)) {
      throw new InvalidAuthoringOutputException("scores and justifications must cover exactly the rubric keys");
    }
    return this;
  }

  /** @param role STUDENT o TUTOR
   * @param content texto del turno */
  public record Turn(String role, String content) {
    /** Rechaza un rol desconocido o un texto vacío o largo. */
    public Turn {
      if (!"STUDENT".equals(role) && !"TUTOR".equals(role)) {
        throw new InvalidAuthoringOutputException("turn role must be STUDENT or TUTOR");
      }
      if (content == null || content.isBlank() || content.length() > MAX_TURN_TEXT) {
        throw new InvalidAuthoringOutputException("turn content must have 1 to 300 characters");
      }
    }
  }
}
