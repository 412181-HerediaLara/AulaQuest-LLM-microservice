package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Lo que rige si el docente no fija nada y lo más alto que puede fijar: los
 * topes de archivos y un techo de interacciones por cada período. */
@Component
public class NotebookCourseBounds {
  /** Separador de período y techo en la propiedad. */
  private static final int PAIR = 2;
  /** Lo que rige sin nada fijado. */
  private final NotebookCoursePolicy defaultPolicy;
  /** Lo más alto que se puede fijar en archivos. */
  private final NotebookFileLimits fileCeiling;
  /** Lo más alto que se puede fijar en interacciones, por período. */
  private final Map<InteractionPeriod, Integer> ceilingByPeriod;

  /** @param notebookParam límites globales del cuaderno
   * @param maxFilesParam archivos por alumno sin nada fijado
   * @param bytesCeilingParam tamaño más alto, debajo del multipart
   * @param filesCeilingParam cantidad de archivos más alta que se puede fijar
   * @param dailyQuotaParam interacciones por día sin nada fijado
   * @param interactionCeilingsParam techos por período: DAILY=200,WEEKLY=1000 */
  @Autowired
  public NotebookCourseBounds(NotebookSettings notebookParam,
      @Value("${llm.agent.notebook.max-files:10}") int maxFilesParam,
      @Value("${llm.agent.notebook.max-file-bytes-ceiling:25165824}") long bytesCeilingParam,
      @Value("${llm.agent.notebook.max-files-ceiling:50}") int filesCeilingParam,
      @Value("${llm.agent.chat.daily-quota:40}") int dailyQuotaParam,
      @Value("${llm.agent.notebook.interaction-limit-ceilings:DAILY=200,WEEKLY=1000,MONTHLY=3000}")
      String interactionCeilingsParam) {
    this(new NotebookCoursePolicy(new NotebookFileLimits(notebookParam.maxFileBytes(), maxFilesParam),
            new NotebookInteractionRule(dailyQuotaParam, InteractionPeriod.DAILY)),
        new NotebookFileLimits(bytesCeilingParam, filesCeilingParam), parse(interactionCeilingsParam));
  }

  /** @param defaultsParam lo que rige sin nada fijado
   * @param fileCeilingsParam lo más alto que se puede fijar en archivos
   * @param interactionCeilingsParam techo de interacciones por período */
  public NotebookCourseBounds(NotebookCoursePolicy defaultsParam, NotebookFileLimits fileCeilingsParam,
      Map<InteractionPeriod, Integer> interactionCeilingsParam) {
    var ceilings = new EnumMap<InteractionPeriod, Integer>(interactionCeilingsParam);
    for (InteractionPeriod period : InteractionPeriod.values()) {
      Integer ceiling = ceilings.get(period);
      if (ceiling == null || ceiling <= 0) {
        throw new IllegalArgumentException("Falta un techo de interacciones positivo para " + period);
      }
    }
    this.defaultPolicy = defaultsParam;
    this.fileCeiling = fileCeilingsParam;
    this.ceilingByPeriod = Map.copyOf(ceilings);
  }

  /** @return lo que rige sin nada fijado */
  public NotebookCoursePolicy defaults() {
    return defaultPolicy;
  }

  /** @return lo más alto que se puede fijar en archivos */
  public NotebookFileLimits fileCeilings() {
    return fileCeiling;
  }

  /** @param period período de las interacciones
   * @return lo más alto que se puede fijar en ese período */
  public int interactionCeiling(InteractionPeriod period) {
    return ceilingByPeriod.get(period);
  }

  /** @return los techos de interacciones, uno por período */
  public Map<InteractionPeriod, Integer> interactionCeilings() {
    return ceilingByPeriod;
  }

  private static Map<InteractionPeriod, Integer> parse(String text) {
    var ceilings = new EnumMap<InteractionPeriod, Integer>(InteractionPeriod.class);
    for (String entry : text.split(",")) {
      String[] pair = entry.split("=");
      if (pair.length != PAIR) {
        throw new IllegalArgumentException("Techo de interacciones mal escrito: " + entry);
      }
      ceilings.put(InteractionPeriod.valueOf(pair[0].strip().toUpperCase(Locale.ROOT)),
          Integer.parseInt(pair[1].strip()));
    }
    return ceilings;
  }
}
