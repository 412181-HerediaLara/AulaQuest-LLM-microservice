package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.List;
import java.util.UUID;

/**
 * Fragmentos utilizables de un documento dentro del rango pedido.
 *
 * @param documentId documento de origen
 * @param fragments fragmentos candidatos
 */
public record DocumentCandidates(UUID documentId, List<SourceFragment> fragments) {

  /** Copia defensiva de la lista. */
  public DocumentCandidates {
    fragments = List.copyOf(fragments);
  }
}
