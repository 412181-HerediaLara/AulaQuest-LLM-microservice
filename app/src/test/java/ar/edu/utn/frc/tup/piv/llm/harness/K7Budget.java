package ar.edu.utn.frc.tup.piv.llm.harness;

/**
 * Peor caso de llamadas de un recorrido de K7, con el mismo criterio que {@link HarnessBudget}: el arnés no empieza
 * un recorrido si su peor caso no entra en lo que queda del tope duro.
 *
 * <p>Un recorrido gasta: turnos del docente con el copiloto (cada uno hasta {@value #CHAT_ATTEMPTS} llamadas: la
 * primera y el reintento con el error); la generación de los casos (generador y ensayo, con regeneraciones, la de
 * {@link HarnessBudget#generationWorstCase()}); el ensayo explícito (una llamada por caso) y la calibración
 * ({@link HarnessBudget#calibrationWorstCase()}). El margen para los reintentos por 429 es el de
 * {@link HarnessBudget#marginFor(long)}.
 *
 * @param generation generación y calibración de la sesión con el máximo de casos
 * @param maxChatTurns turnos de chat que manda el docente como máximo
 */
record K7Budget(HarnessBudget generation, int maxChatTurns) {

  /** Intentos al modelo por turno de chat: el primero y un reintento con el error de validación. */
  static final int CHAT_ATTEMPTS = 2;

  /** @return peor caso de los turnos de chat, sin margen */
  long chatWorstCase() {
    return (long) maxChatTurns * CHAT_ATTEMPTS;
  }

  /** @return peor caso del ensayo explícito de todos los casos, sin margen */
  long rehearsalWorstCase() {
    return generation.cases();
  }

  /** @return peor caso de un recorrido, sin margen */
  long journeyWorstCase() {
    return chatWorstCase() + rehearsalWorstCase() + generation.generationWorstCase()
        + generation.calibrationWorstCase();
  }

  /** @return reserva de un recorrido: peor caso más margen para los reintentos por 429 */
  long journeyReserve() {
    return journeyWorstCase() + HarnessBudget.marginFor(journeyWorstCase());
  }

  /**
   * @param maxCalls tope duro
   * @return recorridos que entran seguro aun si cada uno gastara su reserva entera
   */
  long safeJourneys(long maxCalls) {
    return maxCalls / journeyReserve();
  }

  /**
   * @param spent llamadas ya gastadas
   * @param maxCalls tope duro
   * @param extra reserva de otros pasos que van antes del recorrido
   * @return si el recorrido entra: gastadas más reservas sin pasar el tope
   */
  boolean fits(long spent, long maxCalls, long extra) {
    return HarnessBudget.fits(spent, journeyReserve() + extra, maxCalls);
  }

  /** @return resumen para el reporte */
  String describe() {
    return "peor caso por recorrido = " + journeyReserve() + " llamadas (chat " + chatWorstCase() + " = "
        + maxChatTurns + " turnos × " + CHAT_ATTEMPTS + "; generar " + generation.generationWorstCase() + " = "
        + generation.cases() + " casos × " + (1 + generation.maxRegenerations()) + " intentos × "
        + (1 + generation.rehearsalRepetitions()) + "; ensayo " + rehearsalWorstCase() + "; calibrar "
        + generation.calibrationWorstCase() + " = " + generation.cases() + " × "
        + generation.calibrationRepetitions() + "; más " + HarnessBudget.RATE_LIMIT_MARGIN_PERCENT
        + " % de margen para reintentos por 429)";
  }
}
