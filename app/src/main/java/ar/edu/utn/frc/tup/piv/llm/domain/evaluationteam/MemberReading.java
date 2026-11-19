package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

/** Lo que un miembro del equipo leyó en una dimensión de un caso: nivel,
 * puntaje y el turno del alumno que lo justifica.
 * @param level nivel elegido
 * @param score puntaje de 0 a 100
 * @param turn índice del turno citado
 * @param citation extracto del turno citado */
public record MemberReading(EvaluationLevel level, int score, int turn, String citation) {

  /** @param verdict veredicto de un evaluador en una dimensión
   * @return la lectura equivalente */
  public static MemberReading of(DimensionVerdict verdict) {
    return new MemberReading(verdict.level(), verdict.score(), verdict.citation().turnIndex(),
        verdict.citation().text());
  }
}
