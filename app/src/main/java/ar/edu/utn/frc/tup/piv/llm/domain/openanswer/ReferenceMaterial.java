package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.List;
import java.util.Objects;

// Material de referencia de una pregunta abierta. Sin material, la corrección
// sale NO_SUPPORT y va directo al docente.
/** @param kind de dónde salió
 * @param fragments textos de los fragmentos; vacío si no hay material */
public record ReferenceMaterial(ReferenceKind kind, List<String> fragments) {

  /** Copia los fragmentos y exige que el origen y el contenido coincidan.
   * @throws IllegalArgumentException si NONE trae fragmentos o al revés */
  public ReferenceMaterial {
    Objects.requireNonNull(kind, "kind");
    fragments = List.copyOf(fragments);
    if (kind == ReferenceKind.NONE != fragments.isEmpty()) {
      throw new IllegalArgumentException("Solo NONE va sin fragmentos");
    }
  }

  /** Sin material que respalde la pregunta.
   * @return material vacío de tipo NONE */
  public static ReferenceMaterial none() {
    return new ReferenceMaterial(ReferenceKind.NONE, List.of());
  }

  /** Indica si hay material.
   * @return {@code true} si trae al menos un fragmento */
  public boolean isPresent() {
    return !fragments.isEmpty();
  }
}
