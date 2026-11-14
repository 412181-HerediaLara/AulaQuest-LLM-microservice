package ar.edu.utn.frc.tup.piv.llm.application.port.out.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Puerto de persistencia para el ciclo de vida de los manuales de ayuda.
 */
public interface HelpManualRepositoryPort {

  /**
   * Guarda un nuevo manual de ayuda.
   *
   * @param manual entidad a persistir
   * @return entidad persistida
   */
  HelpManual save(HelpManual manual);

  /**
   * Busca un manual por su identificador.
   *
   * @param id identificador único
   * @return manual si existe
   */
  Optional<HelpManual> findById(UUID id);

  /**
   * Busca un manual por identificador, sin su PDF.
   *
   * @param id identificador único
   * @return manual sin sus bytes, si existe
   */
  Optional<HelpManual> findSummaryById(UUID id);

  /**
   * Obtiene la siguiente versión para audiencia y organización.
   *
   * @param audience audiencia
   * @param organizationId organización (o null para catálogo de plataforma)
   * @return siguiente número de versión (1 si es la primera)
   */
  int nextVersion(HelpAudience audience, UUID organizationId);

  /**
   * Busca la versión actualmente activa para la audiencia y organización.
   *
   * @param audience audiencia
   * @param organizationId organización (o null para catálogo de plataforma)
   * @return manual activo si existe
   */
  Optional<HelpManual> findActive(HelpAudience audience, UUID organizationId);

  /**
   * Manual activo sin su PDF: el de la organización o, si no, el global.
   *
   * @param audience audiencia
   * @param organizationId organización del llamador
   * @return manual activo sin sus bytes, si existe
   */
  Optional<HelpManual> findActiveSummary(HelpAudience audience, UUID organizationId);

  /**
   * Pasa a ACTIVE un manual que sigue en INDEXING.
   *
   * @param id identificador del manual
   * @param at instante de activación
   * @return 1 si se activó; 0 si ya no estaba en INDEXING
   */
  int activateIfIndexing(UUID id, Instant at);

  /**
   * Borra los manuales anteriores del rol (con sus fragmentos).
   *
   * @param audience audiencia
   * @param organizationId organización (o null para plataforma)
   * @param keepId manual que se conserva (los INDEXING tampoco se tocan)
   * @return cantidad de manuales borrados
   */
  int deleteSuperseded(HelpAudience audience, UUID organizationId, UUID keepId);

  /**
   * Borra un manual y sus fragmentos.
   *
   * @param id identificador
   */
  void deleteById(UUID id);

  /**
   * Indica si el rol tiene una indexación en curso.
   *
   * @param audience audiencia
   * @param organizationId organización (o null para plataforma)
   * @return true si hay un manual en INDEXING
   */
  boolean existsIndexing(HelpAudience audience, UUID organizationId);

  /**
   * Registra que la indexación avanzó.
   *
   * @param id identificador del manual
   * @param at instante del avance
   */
  void touchProgress(UUID id, Instant at);

  /**
   * Actualiza el estado, motivo de fallo e instante de activación de un manual.
   *
   * @param id identificador del manual
   * @param status nuevo estado
   * @param failureReason motivo de fallo (o null)
   * @param activatedAt instante de activación (o null)
   */
  void updateStatus(UUID id, HelpManualStatus status, String failureReason, Instant activatedAt);

  /**
   * Actualiza los conteos de páginas y fragmentos extraídos de un manual.
   *
   * @param id identificador del manual
   * @param pageCount cantidad de páginas
   * @param chunkCount cantidad de fragmentos
   */
  void updateCounts(UUID id, int pageCount, int chunkCount);

  /**
   * Lista los manuales filtrando opcionalmente por audiencia, estado y organización.
   *
   * @param audience filtro de audiencia (o null para todas)
   * @param status filtro de estado (o null para todos)
   * @param organizationId filtro de organización (null busca globales)
   * @return lista de manuales ordenados por audiencia asc y versión desc
   */
  List<HelpManual> findAll(HelpAudience audience, HelpManualStatus status, UUID organizationId);

  /**
   * Marca como FAILED las indexaciones que dejaron de avanzar. Si otra
   * avanzó desde el corte, las demás esperan su turno y no se tocan.
   *
   * @param cutoff se afectan las que no avanzaron desde este instante
   * @param reason motivo de fallo
   * @return cantidad de manuales marcados
   */
  int failStaleIndexing(Instant cutoff, String reason);
}
