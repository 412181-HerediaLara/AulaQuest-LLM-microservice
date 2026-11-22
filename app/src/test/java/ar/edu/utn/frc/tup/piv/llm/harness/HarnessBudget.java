package ar.edu.utn.frc.tup.piv.llm.harness;

/**
 * Peor caso de llamadas de un set con {@code golden=generated}, para que el tope {@code harness.maxCalls}
 * sea duro: el arnés no empieza un set si su peor caso no entra en lo que queda.
 *
 * <p>Generar: cada caso pide hasta {@code 1 + maxRegenerations} intentos, y cada intento cuesta una llamada
 * del generador más {@code rehearsalRepetitions} del ensayo. Calibrar: una llamada por caso y repetición.
 * Los reintentos por 429 del gateway se cubren con un margen de {@value #RATE_LIMIT_MARGIN_PERCENT} % sobre
 * ese peor caso.
 *
 * @param cases casos por set
 * @param maxRegenerations regeneraciones por caso fuera de tolerancia ({@code max-regenerations})
 * @param rehearsalRepetitions ensayos por intento ({@code rehearsal-repetitions})
 * @param calibrationRepetitions repeticiones por caso en la calibración ({@code llm.calibration.repetitions})
 */
record HarnessBudget(int cases, int maxRegenerations, int rehearsalRepetitions, int calibrationRepetitions) {

  /** Margen sobre el peor caso para los reintentos por 429, en porcentaje. */
  static final int RATE_LIMIT_MARGIN_PERCENT = 20;

  private static final int PERCENT = 100;

  /** @return peor caso de generar un set, sin margen */
  long generationWorstCase() {
    return (long) cases * (1L + maxRegenerations) * (1L + rehearsalRepetitions);
  }

  /** @return peor caso de calibrar un set, sin margen */
  long calibrationWorstCase() {
    return (long) cases * calibrationRepetitions;
  }

  /** @return margen para los reintentos por 429 de una reserva de {@code base} llamadas */
  static long marginFor(long base) {
    return (base * RATE_LIMIT_MARGIN_PERCENT + PERCENT - 1) / PERCENT;
  }

  /** @return reserva para generar un set: peor caso más margen */
  long generationReserve() {
    return generationWorstCase() + marginFor(generationWorstCase());
  }

  /** @return reserva para calibrar un set: peor caso más margen */
  long calibrationReserve() {
    return calibrationWorstCase() + marginFor(calibrationWorstCase());
  }

  /** @return reserva de un set completo (generar y calibrar), con margen sobre el total */
  long setReserve() {
    long base = generationWorstCase() + calibrationWorstCase();
    return base + marginFor(base);
  }

  /**
   * @param maxCalls tope de la tanda
   * @return sets que entran seguro en el tope aun si cada uno gastara su peor caso
   */
  long safeSets(long maxCalls) {
    return maxCalls / setReserve();
  }

  /**
   * @param spent llamadas ya gastadas
   * @param needed llamadas que reserva el paso que sigue
   * @param maxCalls tope de la tanda
   * @return si el paso entra: tope no alcanzado y gastadas más reservadas sin pasarlo
   */
  static boolean fits(long spent, long needed, long maxCalls) {
    return spent < maxCalls && spent + needed <= maxCalls;
  }

  /** @return resumen para el reporte */
  String describe() {
    return "peor caso por set = " + setReserve() + " llamadas (generar " + generationWorstCase()
        + " = " + cases + " casos × " + (1 + maxRegenerations) + " intentos × " + (1 + rehearsalRepetitions)
        + "; calibrar " + calibrationWorstCase() + " = " + cases + " × " + calibrationRepetitions
        + "; más " + RATE_LIMIT_MARGIN_PERCENT + " % de margen para reintentos por 429)";
  }
}
