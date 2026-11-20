package ar.edu.utn.frc.tup.piv.llm.application.service.team;

/** Lo que el árbitro lee además de los veredictos: lo mismo que A y B.
 * @param baseContext rúbrica, rangos, guía, instrucciones y pautas
 * @param conversation conversación completa, como texto no confiable */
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
