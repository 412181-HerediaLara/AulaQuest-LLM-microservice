package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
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

  /** Retira un manual lógicamente.
   * @param manualId identificador
   * @throws HelpManualNotFoundException si no existe
   */
  public void retire(UUID manualId) {
    HelpManual manual = manualRepository.findById(manualId)
        .orElseThrow(() -> new HelpManualNotFoundException(manualId));
    manualRepository.updateStatus(manualId, HelpManualStatus.RETIRED, null, null);
    LOG.info("Manual retirado [id={}, audiencia={}, version={}]",
        manualId, manual.audience(), manual.version());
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
