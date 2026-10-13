package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.function.Supplier;

/** Otro proceso del mismo material ya escribió una versión con el mismo hash
 * mientras este vectorizaba (#7608). Desenrolla la escritura, que no debe
 * guardar fragmentos duplicados, y lleva la versión ya escrita. */
public class MaterialAlreadyIndexedException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Versión ya escrita, que se devuelve en lugar de la nueva. */
  private final transient RagDocument document;

  /** @param existing versión ya escrita con el mismo hash */
  public MaterialAlreadyIndexedException(RagDocument existing) {
    super("El material ya fue indexado con el mismo hash");
    this.document = existing;
  }

  /** @return la versión ya escrita */
  public RagDocument existing() {
    return document;
  }

  /** @param write escritura de la versión nueva
   * @return la versión escrita, o la que ya estaba con el mismo hash */
  public static RagDocument orExisting(Supplier<RagDocument> write) {
    try {
      return write.get();
    } catch (MaterialAlreadyIndexedException alreadyIndexed) {
      return alreadyIndexed.existing();
    }
  }
}
