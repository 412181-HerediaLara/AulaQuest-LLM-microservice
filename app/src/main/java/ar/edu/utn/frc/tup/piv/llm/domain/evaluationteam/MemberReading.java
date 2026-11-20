package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import java.util.List;
import java.util.Objects;

// Lo que un miembro del equipo leyó en una dimensión de un caso: level (nivel
// elegido), score (0 a 100), turn y citation (el turno del alumno que lo
// justifica), rules (ids que pesaron; vacía si no citó ninguna o si la lectura
// se guardó antes de que se pidieran), discardedRules (ids citados que no
// existían en la corrida) y justification (una frase; vacía si no la dio).
// `//` y no Javadoc: PMD CommentSize.
public record MemberReading(EvaluationLevel level, int score, int turn, String citation, List<String> rules,
    List<String> discardedRules, String justification) {

  /** Normaliza lo que falte: el formato anterior no tenía reglas. */
  public MemberReading {
    rules = List.copyOf(Objects.requireNonNullElse(rules, List.of()));
    discardedRules = List.copyOf(Objects.requireNonNullElse(discardedRules, List.of()));
    justification = Objects.requireNonNullElse(justification, "");
  }

  /** Sin reglas ni justificación.
   * @param levelParam nivel elegido
   * @param scoreParam puntaje de 0 a 100
   * @param turnParam índice del turno citado
   * @param citationParam extracto del turno citado */
  public MemberReading(EvaluationLevel levelParam, int scoreParam, int turnParam, String citationParam) {
    this(levelParam, scoreParam, turnParam, citationParam, List.of(), List.of(), "");
  }

  /** @param verdict veredicto de un evaluador en una dimensión
   * @return la lectura equivalente */
  public static MemberReading of(DimensionVerdict verdict) {
    return new MemberReading(verdict.level(), verdict.score(), verdict.citation().turnIndex(),
        verdict.citation().text(), verdict.rules(), verdict.discardedRules(), verdict.justification());
  }
}
