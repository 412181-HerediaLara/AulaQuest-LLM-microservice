package ar.edu.utn.frc.tup.piv.llm.application.port.out.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSearchResult;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Persistencia y búsqueda vectorial de fragmentos.
 */
public interface HelpManualChunkRepositoryPort {

  /**
   * Inserta un lote de fragmentos con sus embeddings.
   *
   * @param chunks fragmentos a persistir
   */
  void saveAll(List<HelpManualChunk> chunks);

  /**
   * Busca los K fragmentos más cercanos, filtrando en SQL.
   * @param audience audiencia autorizada
   * @param organizationId organización del llamador
   * @param queryVector vector de embedding de la consulta
   * @param topK cantidad máxima de fragmentos a recuperar
   * @return fragmentos ordenados por similitud descendente
   */
  List<HelpSearchResult> searchTopK(
      HelpAudience audience,
      UUID organizationId,
      float[] queryVector,
      int topK);

  /**
   * Elimina todos los fragmentos asociados a un manual.
   *
   * @param manualId identificador del manual
   */
  void deleteByManualId(UUID manualId);

  /**
   * Bloques de una funcionalidad del manual activo de la audiencia.
   *
   * @param audience audiencia autorizada
   * @param organizationId organización del llamador
   * @param featureNumber clave de la funcionalidad (ej. 12.2)
   * @return bloques en orden de aparición; vacío si no existe
   */
  List<HelpManualChunk> findFeatureBlocks(HelpAudience audience, UUID organizationId, String featureNumber);

  /**
   * Funcionalidades del manual activo de la audiencia.
   *
   * @param audience audiencia autorizada
   * @param organizationId organización del llamador
   * @param groupNumber número de grupo, o null para todos
   * @return funcionalidades en orden de aparición
   */
  List<HelpFeatureRef> listFeatures(HelpAudience audience, UUID organizationId, Integer groupNumber);

  /**
   * Texto del apartado de lógica de cada funcionalidad, en una consulta.
   *
   * @param audience audiencia autorizada
   * @param organizationId organización del llamador
   * @return texto de lógica por clave de funcionalidad, en orden
   */
  Map<String, String> listFeaturePurposes(HelpAudience audience, UUID organizationId);
}
