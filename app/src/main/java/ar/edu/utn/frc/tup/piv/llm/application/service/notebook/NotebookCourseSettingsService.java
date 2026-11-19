package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort.Stored;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lo que fija el docente del cuaderno de su curso: topes de archivos y límite
 * de interacciones, dentro de los techos; sin nada fijado rigen los defaults. */
@Service
public class NotebookCourseSettingsService {
  /** Campo del tope de tamaño en el pedido. */
  static final String MAX_FILE_MB = "max_file_mb";
  /** Campo del tope de cantidad en el pedido. */
  static final String MAX_FILES = "max_files";
  /** Campo del límite de interacciones en el pedido. */
  static final String INTERACTION_LIMIT = "interaction_limit";

  /** Lo fijado por curso. */
  private final NotebookCourseSettingsPort settings;
  /** Defaults y techos. */
  private final NotebookCourseBounds bounds;

  /** @param settingsParam lo fijado por curso
   * @param boundsParam defaults y techos */
  public NotebookCourseSettingsService(NotebookCourseSettingsPort settingsParam, NotebookCourseBounds boundsParam) {
    this.settings = settingsParam;
    this.bounds = boundsParam;
  }

  /** @param courseCohortId curso
   * @return lo que rige hoy para los alumnos del curso */
  public NotebookCoursePolicy policy(UUID courseCohortId) {
    return bounds.defaults().overriddenBy(settings.find(courseCohortId).map(Stored::overrides).orElse(null));
  }

  /** @param courseCohortId curso
   * @return lo fijado, lo que rige, los defaults y los techos */
  public CourseSettings view(UUID courseCohortId) {
    return viewOf(settings.find(courseCohortId).orElse(null));
  }

  /** Reemplaza todo lo fijado; quien quiera conservar un valor lo manda igual.
   * @param courseCohortId curso
   * @param change lo nuevo; cada campo en {@code null} vuelve al default
   * @param actor docente que lo cambia
   * @return cómo queda */
  public CourseSettings update(UUID courseCohortId, Change change, UUID actor) {
    var files = bounds.fileCeilings();
    requireRange(change.maxFileBytes(), files.maxFileBytes(), MAX_FILE_MB, files.maxFileMb());
    requireRange(change.maxFiles(), files.maxFiles(), MAX_FILES, files.maxFiles());
    // El techo depende del período que va a regir, fijado o el default.
    var period = change.interactionPeriod() != null ? change.interactionPeriod()
        : bounds.defaults().interactions().period();
    int ceiling = bounds.interactionCeiling(period);
    requireRange(change.interactionLimit(), ceiling, INTERACTION_LIMIT, ceiling);
    if (change.interactionLimit() == null && bounds.defaults().interactions().limit() > ceiling) {
      throw outOfRange(INTERACTION_LIMIT, ceiling);
    }
    var overrides = new NotebookCoursePolicy.Overrides(
        new NotebookFileLimits.Overrides(change.maxFileBytes(), change.maxFiles()),
        new NotebookInteractionRule.Overrides(change.interactionLimit(), change.interactionPeriod()));
    return viewOf(settings.save(courseCohortId, overrides, actor));
  }

  /** Lee, combina y guarda bajo el mismo lock: dos cambios a la vez no se pisan.
   * @param courseCohortId curso
   * @param patch lo que cambia; lo que no viene se conserva
   * @param actor docente que lo cambia
   * @return cómo queda */
  @Transactional
  public CourseSettings patch(UUID courseCohortId, NotebookSettingsPatch patch, UUID actor) {
    settings.lock(courseCohortId);
    var stored = settings.find(courseCohortId).map(Stored::overrides).orElse(null);
    return update(courseCohortId, patch.mergedWith(stored), actor);
  }

  /** @param courseCohortId curso que vuelve a los defaults
   * @return cómo queda */
  @Transactional
  public CourseSettings reset(UUID courseCohortId) {
    settings.lock(courseCohortId);
    settings.delete(courseCohortId);
    return viewOf(null);
  }

  private CourseSettings viewOf(Stored stored) {
    var defaults = bounds.defaults();
    return new CourseSettings(stored, defaults.overriddenBy(stored == null ? null : stored.overrides()),
        defaults, new Ceilings(bounds.fileCeilings(), bounds.interactionCeilings()));
  }

  private static void requireRange(Number value, long max, String field, long shownMax) {
    if (value != null && (value.longValue() <= 0 || value.longValue() > max)) {
      throw outOfRange(field, shownMax);
    }
  }

  private static RuntimeException outOfRange(String field, long shownMax) {
    return CatalogCodes.unprocessable("El valor de " + field + " tiene que estar entre 1 y " + shownMax,
        field, CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("min", 1, "max", shownMax));
  }

  /** Cambio que pide el docente; cada campo en {@code null} vuelve al default.
   * @param maxFileBytes tamaño máximo por archivo, en bytes
   * @param maxFiles cantidad máxima de archivos
   * @param interactionLimit interacciones por período
   * @param interactionPeriod cada cuánto se restablecen */
  public record Change(Long maxFileBytes, Integer maxFiles, Integer interactionLimit,
      InteractionPeriod interactionPeriod) { }

  /** @param files lo más alto en archivos
   * @param interactions lo más alto en interacciones, por período */
  public record Ceilings(NotebookFileLimits files, Map<InteractionPeriod, Integer> interactions) { }

  /** @param stored lo fijado por el docente, o {@code null} si no fijó nada
   * @param effective lo que rige
   * @param defaults lo que rige sin nada fijado
   * @param ceilings lo más alto que se puede fijar */
  public record CourseSettings(Stored stored, NotebookCoursePolicy effective, NotebookCoursePolicy defaults,
      Ceilings ceilings) { }
}
