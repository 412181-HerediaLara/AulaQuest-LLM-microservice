package ar.edu.utn.frc.tup.piv.llm.domain.inference;

/** Armado de JSON pointers (RFC 6901). */
final class SchemaPointers {

  private SchemaPointers() {
  }

  /** @param token nombre de una propiedad
   * @return el nombre escapado para un pointer */
  static String escape(String token) {
    return token.replace("~", "~0").replace("/", "~1");
  }
}
