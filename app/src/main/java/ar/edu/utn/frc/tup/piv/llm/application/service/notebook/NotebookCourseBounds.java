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
 * topes de archivos y de links y notas y, por cada período, un límite de
 * interacciones por defecto y un techo. El techo de links y notas es el de
 * archivos, nunca debajo de su default (llm.agent.notebook.max-own-sources). */
@Component
public class NotebookCourseBounds {
  /** Separador de período y valor en la propiedad. */
  private static final int PAIR = 2;
  /** Lo que rige sin nada fijado. */
  private final NotebookCoursePolicy defaultPolicy;
  /** Lo más alto que se puede fijar en archivos. */
  private final NotebookFileLimits fileCeiling;
  /** Lo más alto que se puede fijar en interacciones, por período. */
  private final Map<InteractionPeriod, Integer> ceilingByPeriod;
  /** Límite de interacciones si solo se fija el período. */
  private final Map<InteractionPeriod, Integer> defaultByPeriod;

  /** @param notebookParam límites globales del cuaderno
   * @param maxFilesParam archivos por alumno sin nada fijado
   * @param bytesCeilingParam tamaño más alto, debajo del multipart
   * @param filesCeilingParam cantidad de archivos más alta que se puede fijar
   * @param defaultsParam límite por período: DAILY=40,WEEKLY=200,MONTHLY=800
   * @param ceilingsParam techo por período: DAILY=200,WEEKLY=1000 */
  @Autowired
  public NotebookCourseBounds(NotebookSettings notebookParam,
      @Value("${llm.agent.notebook.max-files:10}") int maxFilesParam,
      @Value("${llm.agent.notebook.max-file-bytes-ceiling:25165824}") long bytesCeilingParam,
      @Value("${llm.agent.notebook.max-files-ceiling:50}") int filesCeilingParam,
      @Value("${llm.agent.notebook.interaction-limit-defaults:DAILY=${llm.agent.chat.daily-quota:40},"
          + "WEEKLY=200,MONTHLY=800}") String defaultsParam,
      @Value("${llm.agent.notebook.interaction-limit-ceilings:DAILY=200,WEEKLY=1000,MONTHLY=3000}")
      String ceilingsParam) {
    this(new NotebookFileLimits(notebookParam.maxFileBytes(), maxFilesParam, notebookParam.maxOwnSources()),
        new NotebookFileLimits(bytesCeilingParam, filesCeilingParam,
            Math.max(filesCeilingParam, notebookParam.maxOwnSources())),
        parse(defaultsParam), parse(ceilingsParam));
  }

  /** @param defaultFilesParam topes de archivos sin nada fijado
   * @param fileCeilingParam lo más alto que se puede fijar en archivos
   * @param defaultsParam límite de interacciones por defecto de cada período
   * @param ceilingsParam techo de interacciones de cada período */
  public NotebookCourseBounds(NotebookFileLimits defaultFilesParam, NotebookFileLimits fileCeilingParam,
      Map<InteractionPeriod, Integer> defaultsParam, Map<InteractionPeriod, Integer> ceilingsParam) {
    var defaults = complete(defaultsParam);
    var ceilings = complete(ceilingsParam);
    for (InteractionPeriod period : InteractionPeriod.values()) {
      if (defaults.get(period) > ceilings.get(period)) {
        throw new IllegalArgumentException("El límite por defecto de " + period + " pasa su techo");
      }
    }
    this.defaultPolicy = new NotebookCoursePolicy(defaultFilesParam,
        new NotebookInteractionRule(defaults.get(InteractionPeriod.DAILY), InteractionPeriod.DAILY));
    this.fileCeiling = fileCeilingParam;
    this.ceilingByPeriod = Map.copyOf(ceilings);
    this.defaultByPeriod = Map.copyOf(defaults);
  }

  /** Con el mismo límite por defecto para todos los períodos.
   * @param defaultsParam lo que rige sin nada fijado
   * @param fileCeilingParam lo más alto que se puede fijar en archivos
   * @param ceilingsParam techo de interacciones de cada período */
  public NotebookCourseBounds(NotebookCoursePolicy defaultsParam, NotebookFileLimits fileCeilingParam,
      Map<InteractionPeriod, Integer> ceilingsParam) {
    this(defaultsParam.files(), fileCeilingParam, sameForAll(defaultsParam.interactions().limit()), ceilingsParam);
  }

  private static Map<InteractionPeriod, Integer> sameForAll(int limit) {
    var values = new EnumMap<InteractionPeriod, Integer>(InteractionPeriod.class);
    for (InteractionPeriod period : InteractionPeriod.values()) {
      values.put(period, limit);
    }
    return values;
  }

  /** @param stored lo que fijó el docente, o {@code null}
   * @return lo que rige: un período sin límite fijado toma el default de ese período */
  public NotebookCoursePolicy resolve(NotebookCoursePolicy.Overrides stored) {
    if (stored == null) {
      return defaultPolicy;
    }
    var interactions = stored.interactions();
    InteractionPeriod period = interactions.period() != null ? interactions.period()
        : defaultPolicy.interactions().period();
    int limit = interactions.limit() != null ? interactions.limit() : defaultByPeriod.get(period);
    return new NotebookCoursePolicy(defaultPolicy.files().overriddenBy(stored.files()),
        new NotebookInteractionRule(limit, period));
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

  /** @return el límite por defecto de interacciones, uno por período */
  public Map<InteractionPeriod, Integer> interactionDefaults() {
    return defaultByPeriod;
  }

  private static Map<InteractionPeriod, Integer> complete(Map<InteractionPeriod, Integer> values) {
    var copy = new EnumMap<InteractionPeriod, Integer>(InteractionPeriod.class);
    copy.putAll(values);
    for (InteractionPeriod period : InteractionPeriod.values()) {
      Integer value = copy.get(period);
      if (value == null || value <= 0) {
        throw new IllegalArgumentException("Falta un valor de interacciones positivo para " + period);
      }
    }
    return copy;
  }

  private static Map<InteractionPeriod, Integer> parse(String text) {
    var values = new EnumMap<InteractionPeriod, Integer>(InteractionPeriod.class);
    for (String entry : text.split(",")) {
      String[] pair = entry.split("=");
      if (pair.length != PAIR) {
        throw new IllegalArgumentException("Valor de interacciones mal escrito: " + entry);
      }
      values.put(InteractionPeriod.valueOf(pair[0].strip().toUpperCase(Locale.ROOT)),
          Integer.parseInt(pair[1].strip()));
    }
    return values;
  }
}
