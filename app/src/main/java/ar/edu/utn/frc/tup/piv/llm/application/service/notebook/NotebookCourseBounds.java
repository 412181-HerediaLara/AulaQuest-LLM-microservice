package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Lo que rige si el docente no fija nada y lo más alto que puede fijar. */
@Component
public class NotebookCourseBounds {
  /** Lo que rige sin nada fijado. */
  private final NotebookCoursePolicy defaults;
  /** Lo más alto que se puede fijar; el período de las interacciones no tiene techo. */
  private final NotebookCoursePolicy ceilings;

  /** @param notebookParam límites globales del cuaderno
   * @param maxFilesParam archivos por alumno sin nada fijado
   * @param bytesCeilingParam tamaño más alto que se puede fijar
   * @param filesCeilingParam cantidad de archivos más alta que se puede fijar
   * @param dailyQuotaParam interacciones por día sin nada fijado
   * @param interactionCeilingParam interacciones más altas que se pueden fijar */
  @Autowired
  public NotebookCourseBounds(NotebookSettings notebookParam,
      @Value("${llm.agent.notebook.max-files:10}") int maxFilesParam,
      @Value("${llm.agent.notebook.max-file-bytes-ceiling:26214400}") long bytesCeilingParam,
      @Value("${llm.agent.notebook.max-files-ceiling:50}") int filesCeilingParam,
      @Value("${llm.agent.chat.daily-quota:40}") int dailyQuotaParam,
      @Value("${llm.agent.notebook.interaction-limit-ceiling:1000}") int interactionCeilingParam) {
    this(new NotebookCoursePolicy(new NotebookFileLimits(notebookParam.maxFileBytes(), maxFilesParam),
            new NotebookInteractionRule(dailyQuotaParam, InteractionPeriod.DAILY)),
        new NotebookCoursePolicy(new NotebookFileLimits(bytesCeilingParam, filesCeilingParam),
            new NotebookInteractionRule(interactionCeilingParam, InteractionPeriod.MONTHLY)));
  }

  /** @param defaultsParam lo que rige sin nada fijado
   * @param ceilingsParam lo más alto que se puede fijar */
  public NotebookCourseBounds(NotebookCoursePolicy defaultsParam, NotebookCoursePolicy ceilingsParam) {
    this.defaults = defaultsParam;
    this.ceilings = ceilingsParam;
  }

  /** @return lo que rige sin nada fijado */
  public NotebookCoursePolicy defaults() {
    return defaults;
  }

  /** @return lo más alto que se puede fijar */
  public NotebookCoursePolicy ceilings() {
    return ceilings;
  }
}
