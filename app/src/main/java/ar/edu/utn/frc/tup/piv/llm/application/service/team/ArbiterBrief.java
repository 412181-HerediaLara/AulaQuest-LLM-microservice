package ar.edu.utn.frc.tup.piv.llm.application.service.team;

/** Lo que el árbitro lee además de los veredictos de A y B: lo mismo que
 * recibieron ellos. Sin contexto o sin conversación el árbitro decidiría entre
 * dos frases sueltas, así que ninguno de los dos puede faltar.
 * @param baseContext rúbrica con anclas, rangos, guía base, instrucciones del
 *     docente, skills y pautas, armada por {@code EvaluationTeamPrompt.baseContext}
 * @param conversation contexto del desafío y conversación completa, ya
 *     delimitadas como texto no confiable */
public record ArbiterBrief(String baseContext, String conversation) {
  /** Exige el contexto base y la conversación. */
  public ArbiterBrief {
    if (baseContext == null || baseContext.isBlank()) {
      throw new IllegalArgumentException("El árbitro necesita el mismo contexto base que A y B");
    }
    if (conversation == null || conversation.isBlank()) {
      throw new IllegalArgumentException("El árbitro necesita la conversación completa");
    }
  }
}
