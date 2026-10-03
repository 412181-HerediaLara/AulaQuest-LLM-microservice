package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.List;

/**
 * Material elegido por el docente.
 *
 * @param documents documentos con su rango de páginas
 * @param focusTopic tema de foco opcional, solo orienta la preferencia
 */
public record MaterialScope(List<DocumentRange> documents, String focusTopic) {

  /** Copia defensiva de la lista. */
  public MaterialScope {
    documents = copyOrEmpty(documents);
  }

  private static List<DocumentRange> copyOrEmpty(List<DocumentRange> list) {
    return list == null ? List.of() : List.copyOf(list);
  }
}
