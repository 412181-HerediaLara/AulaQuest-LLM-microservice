package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import java.util.List;

/** Lo que un miembro del equipo leyó en una dimensión de un caso: nivel,
 * puntaje, el turno del alumno que lo justifica y las reglas que citó.
 * @param level nivel elegido
 * @param score puntaje de 0 a 100
 * @param turn índice del turno citado
 * @param citation extracto del turno citado
 * @param rules ids de las reglas que pesaron; vacía si no citó ninguna (o si la
 *     lectura se guardó antes de que se pidieran)
 * @param discardedRules ids citados que no existían en la corrida
 * @param justification una frase con el porqué; vacía si no la dio */
public record MemberReading(EvaluationLevel level, int score, int turn, String citation, List<String> rules,
    List<String> discardedRules, String justification) {

  /** Normaliza lo que falte: una lectura guardada con el formato anterior no tiene reglas. */
  public MemberReading {
    rules = rules == null ? List.of() : List.copyOf(rules);
    discardedRules = discardedRules == null ? List.of() : List.copyOf(discardedRules);
    justification = justification == null ? "" : justification;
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
