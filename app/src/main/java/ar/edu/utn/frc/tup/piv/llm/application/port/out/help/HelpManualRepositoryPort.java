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
   * Marca como RETIRED la versión activa de audiencia y organización.
   *
   * @param audience audiencia
   * @param organizationId organización (o null para plataforma)
   * @return cantidad de manuales retirados
   */
  int retireActive(HelpAudience audience, UUID organizationId);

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
   * Marca como FAILED las indexaciones abandonadas.
   *
   * @param cutoff se afectan las creadas antes de este instante
   * @param reason motivo de fallo
   * @return cantidad de manuales marcados
   */
  int failStaleIndexing(Instant cutoff, String reason);
}
