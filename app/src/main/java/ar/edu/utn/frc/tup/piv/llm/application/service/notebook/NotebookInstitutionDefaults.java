package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInstitutionPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookResetTime;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Lo que rige en una organización cuyo ADMIN no guardó nada: los valores
 * {@code llm.agent.notebook.*} del servicio. También da el tope técnico del
 * tamaño de un archivo, que nadie pasa por el límite del multipart. */
@Component
public class NotebookInstitutionDefaults {
  /** Lo que rige sin nada guardado. */
  private final NotebookInstitutionPolicy fallbackPolicy;
  /** Tamaño más alto que admite el multipart, en bytes. */
  private final long fileByteLimit;

  /** @param boundsParam defaults y techos del servicio
   * @param studentKeyParam si la key propia del alumno está permitida
   * @param ownKeyDailyParam tope diario antiabuso con la key propia */
  @Autowired
  public NotebookInstitutionDefaults(NotebookCourseBounds boundsParam,
      @Value("${llm.agent.notebook.student-key-default:false}") boolean studentKeyParam,
      @Value("${llm.agent.notebook.student-key-daily-ceiling:300}") int ownKeyDailyParam) {
    this.fileByteLimit = boundsParam.fileCeilings().maxFileBytes();
    this.fallbackPolicy = new NotebookInstitutionPolicy(
        new NotebookInstitutionPolicy.Switches(true, studentKeyParam, ownKeyDailyParam),
        boundsParam.defaults(), NotebookResetTime.MIDNIGHT,
        new NotebookInstitutionPolicy.Bounds(boundsParam.fileCeilings(), boundsParam.interactionCeilings(),
            boundsParam.interactionDefaults()));
  }

  /** Con el tope diario por defecto con la key propia.
   * @param boundsParam defaults y techos del servicio
   * @param studentKeyParam si la key propia del alumno está permitida */
  public NotebookInstitutionDefaults(NotebookCourseBounds boundsParam, boolean studentKeyParam) {
    this(boundsParam, studentKeyParam, NotebookInstitutionPolicy.Switches.DEFAULT_STUDENT_KEY_DAILY_LIMIT);
  }

  /** @return lo que rige sin nada guardado */
  public NotebookInstitutionPolicy fallback() {
    return fallbackPolicy;
  }

  /** @return tamaño más alto que admite el multipart, en bytes */
  public long technicalFileBytes() {
    return fileByteLimit;
  }

  /** El default de cada período cuando el curso cambia solo el período: el de
   * la organización para su período y, en los otros, el del servicio sin pasar
   * el techo nuevo.
   * @param rule preguntas que fija la organización
   * @param ceilings techo de cada período
   * @return el default de cada período */
  public Map<InteractionPeriod, Integer> interactionDefaults(
      NotebookInteractionRule rule, Map<InteractionPeriod, Integer> ceilings) {
    var values = new EnumMap<InteractionPeriod, Integer>(InteractionPeriod.class);
    var serviceDefaults = fallbackPolicy.bounds().interactionDefaults();
    for (InteractionPeriod period : InteractionPeriod.values()) {
      values.put(period, Math.min(serviceDefaults.get(period), ceilings.get(period)));
    }
    values.put(rule.period(), rule.limit());
    return values;
  }
}
