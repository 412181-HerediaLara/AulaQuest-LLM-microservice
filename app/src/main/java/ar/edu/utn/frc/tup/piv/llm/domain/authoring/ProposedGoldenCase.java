package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.List;
import java.util.Map;
import java.util.Set;

// Un caso propuesto por la IA, en borrador hasta que el docente lo cargue.
// @param targetLevel nivel: LOW, MEDIUM o HIGH
// @param transcript conversación alumno↔tutor
// @param referenceScores nota por dimensión, 0-100 (objetivo si TARGET_SOURCE)
// @param scoreJustifications por qué cada nota @param rehearsalScores ensayo
// @param referenceSource origen de la referencia, o null si es docente
// @param generation cómo se generó (intentos y tolerancia), o null si no se midió
public record ProposedGoldenCase(String targetLevel, List<Turn> transcript, Map<String, Integer> referenceScores,
    Map<String, String> scoreJustifications, Map<String, Integer> rehearsalScores, String referenceSource,
    Generation generation) {
  /** Procedencia de la referencia cuando es el vector objetivo y no lo decide
   * el modelo. */
  public static final String TARGET_SOURCE = "TARGET";
  /** Niveles de la pista del caso. */
  public static final List<String> LEVELS = List.of("LOW", "MEDIUM", "HIGH");
  /** Turnos mínimos y máximos de una conversación. */
  private static final int MIN_TURNS = 2;
  /** Turnos máximos de una conversación. */
  private static final int MAX_TURNS = 12;
  /** Largo máximo de un turno o una justificación. */
  private static final int MAX_TEXT = 2000;
  /** Nota máxima. */
  private static final int MAX_SCORE = 100;

  /** Caso sin ensayo y con la referencia cargada a mano (o sin procedencia).
   * @param level pista del nivel
   * @param conversation conversación
   * @param scores notas de referencia
   * @param justifications justificaciones */
  public ProposedGoldenCase(String level, List<Turn> conversation, Map<String, Integer> scores,
      Map<String, String> justifications) {
    this(level, conversation, scores, justifications, Map.of(), null, null);
  }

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
    Map<String, Integer> rehearsal = rehearsalScores == null ? Map.of() : rehearsalScores;
    if (rehearsal.values().stream().anyMatch(s -> s == null || s < 0 || s > MAX_SCORE)) {
      throw new InvalidAuthoringOutputException("rehearsal_scores must be integers between 0 and 100");
    }
    referenceScores = Map.copyOf(scores);
    scoreJustifications = Map.copyOf(reasons);
    rehearsalScores = Map.copyOf(rehearsal);
  }

  /** @param keys claves pedidas
   * @return el mismo caso, si nota y justifica exactamente esas claves; el
   *     ensayo, si lo hay, también */
  public ProposedGoldenCase requireKeys(List<String> keys) {
    Set<String> expected = Set.copyOf(keys);
    if (!referenceScores.keySet().equals(expected) || !scoreJustifications.keySet().equals(expected)) {
      throw new InvalidAuthoringOutputException("scores and justifications must cover exactly the rubric keys");
    }
    if (!rehearsalScores.isEmpty() && !rehearsalScores.keySet().equals(expected)) {
      throw new InvalidAuthoringOutputException("rehearsal scores must cover exactly the rubric keys");
    }
    return this;
  }

  /** Cómo se generó un caso de la propuesta asistida (informativo).
   * @param attempts intentos de generación que llevó, desde 1
   * @param outsideTolerance si el elegido quedó fuera de tolerancia */
  public record Generation(int attempts, boolean outsideTolerance) {
    /** Mínimo de intentos. */
    private static final int MIN_ATTEMPTS = 1;

    /** Exige al menos un intento. */
    public Generation {
      if (attempts < MIN_ATTEMPTS) {
        throw new InvalidAuthoringOutputException("generation attempts must be at least 1");
      }
    }
  }

  /** @param role STUDENT o TUTOR
   * @param content texto del turno */
  public record Turn(String role, String content) {
    /** Rechaza un rol desconocido o un texto vacío o largo. */
    public Turn {
      if (!"STUDENT".equals(role) && !"TUTOR".equals(role)) {
        throw new InvalidAuthoringOutputException("turn role must be STUDENT or TUTOR");
      }
      if (content == null || content.isBlank() || content.length() > MAX_TEXT) {
        throw new InvalidAuthoringOutputException("turn content must have 1 to 2000 characters");
      }
    }
  }
}
