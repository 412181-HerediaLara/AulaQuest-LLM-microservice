package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalRubricPort;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ApprovedDetailedPrompt;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Lectura del prompt detallado aprobado de una plantilla institucional. */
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
   * @return el prompt aprobado, o vacío si no lo hay o la versión no es
   *     institucional */
  public Optional<ApprovedDetailedPrompt> find(UUID versionId) {
    return rubrics.findDetailedPrompt(versionId);
  }
}
