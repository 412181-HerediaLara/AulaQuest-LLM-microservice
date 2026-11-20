package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

// Término clave que dejó el docente al corregir (registro 2026-11-19): el
// término como lo escribió y sus sinónimos, cualquiera de los cuales alcanza.
// Puede tener varias palabras ("alto nivel"); entonces cuentan todas juntas.
/** @param term término como lo escribió el docente
 * @param synonyms otras formas que cuentan como el término; vacía si no hay */
public record TeacherKeyTerm(String term, List<String> synonyms) {

  // Copia los sinónimos aceptando un null adentro: así el validador del pedido
  // lo rechaza con su posición (400) en vez de fallar acá.
  /** Exige el término y copia los sinónimos; sin sinónimos, lista vacía. */
  public TeacherKeyTerm {
    Objects.requireNonNull(term, "term");
    synonyms = copyOf(synonyms);
  }

  private static List<String> copyOf(List<String> synonyms) {
    return synonyms == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(synonyms));
  }
}
