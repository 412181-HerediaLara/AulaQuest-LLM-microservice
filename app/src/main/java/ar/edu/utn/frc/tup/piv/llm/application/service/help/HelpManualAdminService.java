package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Servicio de administración de manuales de ayuda. */
@Service
public class HelpManualAdminService {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(HelpManualAdminService.class);

  /** Repositorio de manuales. */
  private final HelpManualRepositoryPort manualRepository;

  /** Constructor.
   * @param manualRepositoryParam repositorio de manuales
   */
  public HelpManualAdminService(HelpManualRepositoryPort manualRepositoryParam) {
    this.manualRepository = manualRepositoryParam;
  }

  /** Lista manuales con filtros.
   * @param audiencia filtro
   * @param estado filtro
   * @param organizationId filtro
   * @return lista ordenada
   */
  public List<HelpManual> list(HelpAudience audiencia, HelpManualStatus estado, UUID organizationId) {
    return manualRepository.findAll(audiencia, estado, organizationId);
  }

  /** Borra un manual que no está en uso: uno que falló o quedó de versiones previas.
   * @param manualId identificador
   * @throws HelpManualNotFoundException si no existe
   * @throws HelpManualConflictException si está activo o indexándose
   */
  public void remove(UUID manualId) {
    HelpManual manual = manualRepository.findSummaryById(manualId)
        .orElseThrow(() -> new HelpManualNotFoundException(manualId));
    if (manual.status() == HelpManualStatus.ACTIVE) {
      throw new HelpManualConflictException(
          "No se puede retirar el manual activo porque los usuarios quedarían sin ayuda."
              + " Para actualizarlo, subí un manual nuevo: reemplaza al actual.");
    }
    if (manual.status() == HelpManualStatus.INDEXING) {
      throw new HelpManualConflictException(
          "El manual se está indexando. Esperá a que termine para poder borrarlo.");
    }
    manualRepository.deleteById(manualId);
    LOG.info("Manual borrado [id={}, audiencia={}, estado={}]", manualId, manual.audience(), manual.status());
  }

  /** Obtiene un manual con su PDF original para la vista previa.
   * @param manualId identificador
   * @return manual con sus bytes
   * @throws HelpManualNotFoundException si no existe
   */
  public HelpManual getForPreview(UUID manualId) {
    return manualRepository.findById(manualId)
        .orElseThrow(() -> new HelpManualNotFoundException(manualId));
  }
}
