package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalRubricPort;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Lectura del prompt de una plantilla institucional: el aprobado o, si no lo
 * tiene, el user prompt con que se guardó. */
@Service
@DetailedPromptEnabled
public class InstitutionalDetailedPromptService {
  /** Plantillas institucionales. */
  private final InstitutionalRubricPort rubrics;

  /** @param rubricsParam plantillas institucionales */
  public InstitutionalDetailedPromptService(InstitutionalRubricPort rubricsParam) {
    this.rubrics = rubricsParam;
  }

  /** @param versionId versión de plantilla institucional
   * @return el prompt aprobado o, si no lo tiene, su user prompt; vacío si no
   *     hay ninguno o la versión no es institucional vigente */
  public Optional<InstitutionalRubricPort.PromptView> find(UUID versionId) {
    return rubrics.findPrompt(versionId);
  }
}
