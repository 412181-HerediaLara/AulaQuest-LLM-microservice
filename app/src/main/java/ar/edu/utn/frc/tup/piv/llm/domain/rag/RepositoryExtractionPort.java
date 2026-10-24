package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Resolver, descargar y extraer un repositorio de GitHub es un detalle de
 * proveedor: se aísla detrás de un puerto, igual que `UrlExtractionPort`. */
public interface RepositoryExtractionPort {

  /** @param ref repositorio, revisión y subdirectorio a leer
   * @param limits límites de cantidad, tamaño y profundidad
   * @return el repositorio resuelto, con sus páginas y su manifiesto
   * @throws RepositoryExtractionException si el repositorio no se puede leer */
  RepositorySnapshot extract(RepositoryRef ref, RepositoryLimits limits);
}
