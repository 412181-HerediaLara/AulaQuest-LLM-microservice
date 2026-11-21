package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Proveedores BYOK del catálogo, sin credencial del sistema: los carga el
 * ADMIN para la organización o un PROFESOR para su curso. Baja lógica. */
public interface ByokProviderPort {
  /** @param organizationId organización
   * @return los proveedores vigentes de la organización (sin los de curso) */
  List<CatalogProvider> listOrganization(UUID organizationId);

  /** @param organizationId organización
   * @param courseId curso
   * @return los vigentes de la organización y los de ese curso */
  List<CatalogProvider> listForCourse(UUID organizationId, UUID courseId);

  /** @param organizationId organización
   * @param id proveedor
   * @return el proveedor vigente de la organización, de cualquier alcance */
  Optional<CatalogProvider> find(UUID organizationId, UUID id);

  /** @param organizationId organización
   * @param courseOrNull curso, o {@code null} para solo la organización
   * @param provider identificador público (ByokProviderId)
   * @return el vigente con ese identificador en el alcance pedido */
  Optional<CatalogProvider> findActive(UUID organizationId, UUID courseOrNull, String provider);

  /** @param organizationId organización
   * @return los proveedores vigentes de la organización, de todos los alcances */
  List<CatalogProvider> listAllActive(UUID organizationId);

  /** Toma, hasta el fin de la transacción, un bloqueo estable de la organización
   * que serializa las altas del catálogo (límites, duplicados y URLs).
   * @param organizationId organización */
  void lockOrganization(UUID organizationId);

  /** @param organizationId organización
   * @param provider identificador público
   * @return si hay un proveedor vigente con ese identificador (cualquier alcance) */
  boolean existsActive(UUID organizationId, String provider);

  /** Crea el proveedor; un vigente repetido en el alcance lo rechaza la base.
   * @param organizationId organización
   * @param fresh datos del proveedor
   * @param actor quien lo carga
   * @param at instante del alta
   * @return el proveedor creado */
  CatalogProvider create(UUID organizationId, NewProvider fresh, UUID actor, Instant at);

  /** Baja lógica.
   * @param organizationId organización
   * @param id proveedor
   * @param at instante de la baja
   * @return si estaba vigente */
  boolean remove(UUID organizationId, UUID id, Instant at);

  /** @param organizationId organización
   * @return cuántos proveedores vigentes tiene la organización (sin los de curso) */
  int countOrganization(UUID organizationId);

  /** @param organizationId organización
   * @param courseId curso
   * @return cuántos proveedores vigentes cargó ese curso */
  int countCourse(UUID organizationId, UUID courseId);

  /** @param organizationId organización
   * @return modelos de organización por proveedor; sin modelos no aparece */
  Map<UUID, Integer> modelCounts(UUID organizationId);

  // Datos de un proveedor nuevo.
  // - courseCohortId: curso del PROFESOR, o null si lo carga el ADMIN
  // - provider: identificador público (ByokProviderId)
  // - label: nombre para mostrar
  // - baseUrl: URL base https sin barra final
  // - knownId: id de la lista fija, o null si es "otro proveedor"
  record NewProvider(UUID courseCohortId, String provider, String label, String baseUrl, String knownId) { }

  // Un proveedor del catálogo.
  // - courseCohortId: null si es de la organización
  // - provider: identificador público, derivado del host
  // - knownId: id de la lista fija, o null
  record CatalogProvider(UUID id, UUID organizationId, UUID courseCohortId, String provider, String label,
      String baseUrl, String knownId, UUID createdBy, Instant createdAt) { }
}
