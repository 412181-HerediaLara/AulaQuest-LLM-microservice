package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Resolver, descargar y extraer un repositorio de GitHub es un detalle de
 * proveedor: se aísla detrás de un puerto, igual que `UrlExtractionPort`. */
public interface RepositoryExtractionPort {

  /** @param url enlace de GitHub del material
   * @param ref rama, tag o commit pedido, o {@code null} para usar el de la URL
   * @param path subdirectorio pedido, o {@code null} para usar el de la URL
   * @param limits límites de cantidad, tamaño y profundidad
   * @return el repositorio resuelto, con sus páginas y su manifiesto
   * @throws RepositoryExtractionException si el repositorio no se puede leer */
  RepositorySnapshot extract(String url, String ref, String path, RepositoryLimits limits);
}
