package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionSettingsPort;
import org.springframework.stereotype.Component;

/** Lo de la institución que miran los límites del PDF (SDD 22).
 * @param policies lo que fija la institución para cada curso
 * @param rows configuración guardada de la organización
 * @param defaults lo que rige sin configuración guardada */
@Component
public record NotebookPdfInstitutions(NotebookInstitutionPolicyPort policies, NotebookInstitutionSettingsPort rows,
    NotebookInstitutionDefaults defaults) { }
