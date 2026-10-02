package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.util.List;

/** Vectores devueltos por un proveedor, uno por texto y en el mismo orden del
 * pedido.
 * @param vectors vectores densos crudos, sin validar dimensión
 * @param inputTokens tokens de entrada informados por el proveedor
 *     (0 si no informa) */
public record ProviderEmbeddings(List<float[]> vectors, int inputTokens) {
  /** Copia defensivamente {@code vectors} a una lista inmutable. */
  public ProviderEmbeddings {
    vectors = List.copyOf(vectors);
  }
}
