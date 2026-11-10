package ar.edu.utn.frc.tup.piv.llm.application.service.help;

/**
 * Elige una frase entre varias de forma estable: la misma pregunta recibe siempre
 * la misma variante, y preguntas distintas reciben variantes distintas.
 */
final class HelpPhrases {

  private HelpPhrases() {
  }

  /**
   * @param seed texto que decide la variante (la pregunta)
   * @param variants frases posibles
   * @return una de las frases
   */
  static String pick(String seed, String... variants) {
    int hash = seed == null ? 0 : seed.hashCode();
    return variants[Math.floorMod(hash, variants.length)];
  }
}
