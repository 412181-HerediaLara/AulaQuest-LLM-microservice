package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.studentkey.RetentionClass;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Modelos del sistema que el ADMIN habilita para la key del alumno. */
public interface ByokModelPort {
  /** Modo de prueba de la key: {@code GET /models} del proveedor. */
  String PROBE_MODELS = "MODELS";
  /** Modo de prueba de la key: una inferencia de un token, para los hosts
   * sin {@code /models}. */
  String PROBE_CHAT_1_TOKEN = "CHAT_1_TOKEN";

  /** @param organizationId organización del ADMIN
   * @return los modelos de chat del sistema con credencial activa de la
   *     organización (de cualquier adaptador admitido) y los del catálogo sin
   *     credencial, con sus marcas; los de curso no aparecen y los despliegues
   *     sin proveedor derivable tampoco */
  List<ByokModel> list(UUID organizationId);

  /** Reemplaza las marcas de la organización en una transacción. Conserva
   * quién y cuándo aceptó un modelo que ya estaba aceptado.
   * @param organizationId organización del ADMIN
   * @param marks marcas a dejar; los modelos que no vienen quedan sin marca
   * @param actor ADMIN que las cambia
   * @param at instante del cambio */
  void replace(UUID organizationId, List<Mark> marks, UUID actor, Instant at);

  /** @param organizationId organización del ADMIN
   * @param deploymentIds despliegues a comprobar
   * @return los que existen en la organización con un adaptador admitido */
  Set<UUID> existing(UUID organizationId, Set<UUID> deploymentIds);

  /** Da de alta un modelo de Codex en el catálogo de la organización. La fila no
   * lleva credencial del sistema: la llamada siempre usa la del alumno.
   * @param organizationId organización del ADMIN
   * @param modelId modelo del proveedor
   * @return el modelo creado */
  ByokModel addCatalogModel(UUID organizationId, String modelId);

  /** @param organizationId organización del ADMIN
   * @param deploymentId despliegue del catálogo
   * @return el modelo de catálogo de la organización (Codex o proveedor del
   *     catálogo, sin los de curso), si existe y está habilitado */
  Optional<ByokModel> catalogModel(UUID organizationId, UUID deploymentId);

  /** @param organizationId organización del ADMIN
   * @param modelId modelo del proveedor
   * @return si ya hay un modelo de Codex habilitado con ese identificador */
  boolean catalogModelExists(UUID organizationId, String modelId);

  /** @param organizationId organización
   * @param deploymentId despliegue
   * @return si pertenece al catálogo de proveedores */
  boolean isProviderCatalogModel(UUID organizationId, UUID deploymentId);

  /** Da de baja un modelo de catálogo (Codex o de proveedor del catálogo, de
   * organización o de curso). Si alguna referencia lo impide, lo deja
   * deshabilitado en vez de borrarlo.
   * @param organizationId organización del ADMIN
   * @param deploymentId despliegue del catálogo
   * @return si existía y quedó fuera del catálogo */
  boolean removeCatalogModel(UUID organizationId, UUID deploymentId);

  /** Da de alta un modelo de un proveedor del catálogo, sin credencial.
   * @param organizationId organización
   * @param byokProviderId proveedor vigente del catálogo
   * @param courseOrNull curso del PROFESOR, o {@code null} si lo carga el ADMIN
   * @param modelId modelo del proveedor
   * @return el modelo creado, sin marcas */
  ByokModel addProviderModel(UUID organizationId, UUID byokProviderId, UUID courseOrNull, String modelId);

  /** @param organizationId organización
   * @param courseId curso
   * @return los modelos de catálogo cargados por ese curso, con sus marcas */
  List<ByokModel> listCourse(UUID organizationId, UUID courseId);

  // Marca un modelo de catálogo para Ask y Agent en el mismo alta.
  /** @param organizationId organización
   * @param deploymentId despliegue de catálogo
   * @param retention retención declarada
   * @param accepted si quien lo carga acepta la retención
   * @param actor quien lo carga
   * @param at instante */
  void markCatalogModel(UUID organizationId, UUID deploymentId, RetentionClass retention, boolean accepted,
      UUID actor, Instant at);

  /** Compara por el id público del proveedor, no por su fila (ADR-037 D4).
   * @param organizationId organización
   * @param provider id público del proveedor del catálogo
   * @param courseOrNull curso, o {@code null} para los de la organización
   * @param modelId modelo del proveedor
   * @return si ya hay un modelo habilitado igual en ese alcance */
  boolean providerModelExists(UUID organizationId, String provider, UUID courseOrNull, String modelId);

  /** @param organizationId organización
   * @param provider id público del proveedor del catálogo
   * @param modelId modelo del proveedor
   * @return los despliegues habilitados de ese modelo en cualquier curso */
  List<UUID> courseCopies(UUID organizationId, String provider, String modelId);

  /** Pasa las copias de curso al modelo de la organización (ADR-037 D4):
   * repunta sus fijados y las saca con {@link #removeCatalogModel}.
   * @param organizationId organización
   * @param copies despliegues de curso del mismo proveedor y modelo
   * @param target despliegue de la organización que los reemplaza */
  void promoteCourseCopies(UUID organizationId, List<UUID> copies, UUID target);

  /** @param organizationId organización
   * @param courseOrNull curso, o {@code null} para los modelos de organización
   * @return cuántos modelos de catálogo hay habilitados en ese alcance */
  int countCatalogModels(UUID organizationId, UUID courseOrNull);

  /** Da de baja todos los modelos de un proveedor, de organización y de cursos,
   * con la misma regla que {@link #removeCatalogModel}.
   * @param organizationId organización
   * @param byokProviderId proveedor del catálogo
   * @return cuántos modelos dio de baja */
  int removeProviderModels(UUID organizationId, UUID byokProviderId);

  // Un modelo del sistema con las marcas del ADMIN.
  // - deploymentId: despliegue del sistema
  // - provider: identificador público del proveedor (ByokProviderId)
  // - modelId: modelo del proveedor
  // - displayName: nombre para mostrar
  // - tutorEnabled: habilitado para el tutor
  // - codeAgentEnabled: habilitado para Ask y Agent
  // - origin: adaptador y URL del despliegue
  // - policy: retención declarada, aceptación del ADMIN y prueba
  record ByokModel(UUID deploymentId, String provider, String modelId, String displayName, boolean tutorEnabled,
      boolean codeAgentEnabled, Origin origin, Policy policy) {
    /** @return si el ADMIN lo habilitó para alguna función */
    public boolean marked() {
      return tutorEnabled || codeAgentEnabled;
    }
  }

  /** De dónde sale el modelo.
   * @param providerKey adaptador instalado (openai-compatible, gemini,
   *     anthropic)
   * @param baseUrl URL base del despliegue, o {@code null} si el adaptador
   *     tiene host propio
   * @param providerLabel nombre para mostrar del proveedor */
  record Origin(String providerKey, String baseUrl, String providerLabel) { }

  // Retención y prueba de un modelo.
  // - retentionClass: retención declarada por el ADMIN (o la derivada)
  // - acceptedForAssistedLevels: el ADMIN lo aceptó para ASISTIDO y AGENTE
  // - acceptedBy: ADMIN que lo aceptó, o null
  // - acceptedAt: cuándo lo aceptó, o null
  // - probeMode: MODELS o CHAT_1_TOKEN
  record Policy(RetentionClass retentionClass, boolean acceptedForAssistedLevels, UUID acceptedBy,
      Instant acceptedAt, String probeMode) {
    /** @param retention clase de retención
     * @return la política sin aceptación y con prueba por {@code /models} */
    public static Policy defaults(RetentionClass retention) {
      return new Policy(retention, false, null, null, PROBE_MODELS);
    }
  }

  // Marca del ADMIN sobre un modelo. Lo que viene en null conserva el valor
  // actual (o la retención derivada del host si el modelo no tenía marca).
  // - deploymentId: despliegue
  // - tutorEnabled: marca del tutor
  // - codeAgentEnabled: marca de Ask y Agent
  // - retentionClass: retención declarada
  // - acceptedForAssistedLevels: aceptación para ASISTIDO y AGENTE
  // - probeMode: MODELS o CHAT_1_TOKEN
  record Mark(UUID deploymentId, boolean tutorEnabled, boolean codeAgentEnabled, RetentionClass retentionClass,
      Boolean acceptedForAssistedLevels, String probeMode) { }
}
