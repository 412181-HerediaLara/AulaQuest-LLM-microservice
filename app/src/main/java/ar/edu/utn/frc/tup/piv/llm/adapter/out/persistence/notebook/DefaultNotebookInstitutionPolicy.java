package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseBounds;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.ResetSchedule;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Lo de la institución leído de la configuración del servicio
 * ({@code llm.agent.notebook.*}), igual para todas las organizaciones, hasta
 * que el ADMIN lo fije por organización: entonces lo reemplaza su tabla. */
@Component
public class DefaultNotebookInstitutionPolicy implements NotebookInstitutionPolicyPort {
  /** Lo mismo para todas las organizaciones. */
  private final Institution institution;

  /** @param notebookParam activación global del cuaderno
   * @param boundsParam defaults y techos de archivos y preguntas
   * @param studentKeyParam si se permite la key del alumno
   * @param priceParam precio por pregunta con la key de la institución */
  public DefaultNotebookInstitutionPolicy(NotebookSettings notebookParam, NotebookCourseBounds boundsParam,
      @Value("${llm.agent.notebook.student-key-default:false}") boolean studentKeyParam,
      @Value("${llm.agent.notebook.question-price-credits:0}") long priceParam) {
    var defaults = boundsParam.defaults();
    this.institution = new Institution(notebookParam.enabled(), studentKeyParam,
        new Limits(defaults.files(), boundsParam.fileCeilings(), boundsParam.interactionDefaults(),
            boundsParam.interactionCeilings()),
        ResetSchedule.standard(defaults.interactions().period()), priceParam);
  }

  /** {@inheritDoc} */
  @Override
  public Institution current() {
    return institution;
  }
}
