package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort.Stored;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionPolicyPort.Institution;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCourseExtras;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.ResetSchedule;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lo que fija el docente del cuaderno de su curso. Con la key de la
 * institución, dentro de sus máximos; con la key del docente, sin máximos
 * salvo el techo de subida. Lo que no fija sigue a la institución. */
@Service
public class NotebookCourseSettingsService {
  /** Campo del tope de tamaño en el pedido. */
  static final String MAX_FILE_MB = "max_file_mb";
  /** Campo del tope de cantidad en el pedido. */
  static final String MAX_FILES = "max_files";
  /** Campo del límite de interacciones en el pedido. */
  static final String INTERACTION_LIMIT = "interaction_limit";
  /** Campo del día de reinicio en el pedido. */
  static final String RESET_DAY = "reset_day";
  /** Campo del precio en el pedido. */
  static final String PRICE = "question_price_credits";
  /** Campo de la key del alumno en el pedido. */
  static final String STUDENT_KEY = "student_key_enabled";

  /** Lo fijado por curso. */
  private final NotebookCourseSettingsPort settings;
  /** Lo que fija la institución. */
  private final NotebookInstitutionPolicyPort institutions;
  /** Si el curso responde con la key del docente. */
  private final AgentChatPolicy keys;
  /** Techo técnico de cada archivo, el del multipart. */
  private final long uploadLimitBytes;

  /** @param settingsParam lo fijado por curso
   * @param institutionsParam lo que fija la institución
   * @param keysParam si el curso responde con la key del docente
   * @param uploadLimitParam techo de cada archivo, en bytes */
  public NotebookCourseSettingsService(NotebookCourseSettingsPort settingsParam,
      NotebookInstitutionPolicyPort institutionsParam, AgentChatPolicy keysParam,
      @Value("${llm.agent.notebook.upload-limit-bytes:26214400}") long uploadLimitParam) {
    this.settings = settingsParam;
    this.institutions = institutionsParam;
    this.keys = keysParam;
    this.uploadLimitBytes = uploadLimitParam;
  }

  /** @param courseCohortId curso
   * @return los topes y el límite que rigen hoy para los alumnos del curso */
  public NotebookCoursePolicy policy(UUID courseCohortId) {
    return effective(courseCohortId).policy();
  }

  /** @param courseCohortId curso
   * @return todo lo que rige hoy en el curso */
  public Effective effective(UUID courseCohortId) {
    var stored = settings.find(courseCohortId).map(Stored::overrides).orElse(null);
    return resolve(institutions.current(), stored, keys.personalFirst(courseCohortId));
  }

  /** @param courseCohortId curso
   * @return si el cuaderno está disponible en el curso */
  public boolean notebookOn(UUID courseCohortId) {
    return extrasOf(courseCohortId).notebookOn(institutions.current().enabled());
  }

  /** @param courseCohortId curso
   * @return si el alumno puede usar su propia key en el cuaderno del curso */
  public boolean studentKeyOn(UUID courseCohortId) {
    return extrasOf(courseCohortId).studentKeyOn(institutions.current().studentKeyAllowed());
  }

  /** @param courseCohortId curso
   * @return lo fijado, lo que rige, lo de la institución y los máximos */
  public CourseSettings view(UUID courseCohortId) {
    return viewOf(courseCohortId, settings.find(courseCohortId).orElse(null));
  }

  /** Reemplaza todo lo fijado; quien quiera conservar un valor lo manda igual.
   * @param courseCohortId curso
   * @param change lo nuevo; cada campo en {@code null} vuelve al default
   * @param actor docente que lo cambia
   * @return cómo queda */
  public CourseSettings update(UUID courseCohortId, Change change, UUID actor) {
    var institution = institutions.current();
    boolean teacherKey = keys.personalFirst(courseCohortId);
    var period = change.interactionPeriod() != null ? change.interactionPeriod() : institution.reset().period();
    var limits = institution.limits();
    if (teacherKey) {
      requireRange(change.maxFileBytes(), uploadLimitBytes, MAX_FILE_MB, uploadLimitBytes / NotebookFileLimits.BYTES_PER_MB);
      requireRange(change.maxFiles(), Integer.MAX_VALUE, MAX_FILES, Integer.MAX_VALUE);
      requireRange(change.interactionLimit(), Integer.MAX_VALUE, INTERACTION_LIMIT, Integer.MAX_VALUE);
    } else {
      var files = limits.fileCeilings();
      requireRange(change.maxFileBytes(), files.maxFileBytes(), MAX_FILE_MB, files.maxFileMb());
      requireRange(change.maxFiles(), files.maxFiles(), MAX_FILES, files.maxFiles());
      int ceiling = limits.interactionCeilings().get(period);
      requireRange(change.interactionLimit(), ceiling, INTERACTION_LIMIT, ceiling);
    }
    var extras = change.extras();
    if (extras.resetDay() != null && (change.interactionPeriod() == null
        || !ResetSchedule.validDay(change.interactionPeriod(), extras.resetDay()))) {
      throw invalid(RESET_DAY, "El valor de reset_day no corresponde al período fijado en interaction_period");
    }
    var overrides = new NotebookCoursePolicy.Overrides(
        new NotebookFileLimits.Overrides(change.maxFileBytes(), change.maxFiles()),
        new NotebookInteractionRule.Overrides(change.interactionLimit(), change.interactionPeriod()), extras);
    return viewOf(courseCohortId, settings.save(courseCohortId, overrides, actor));
  }

  /** Lee, combina y guarda bajo el mismo lock: dos cambios a la vez no se pisan.
   * El precio y la key del alumno se validan solo si vienen en el pedido.
   * @param courseCohortId curso
   * @param patch lo que cambia; lo que no viene se conserva
   * @param actor docente que lo cambia
   * @return cómo queda */
  @Transactional
  public CourseSettings patch(UUID courseCohortId, NotebookSettingsPatch patch, UUID actor) {
    settings.lock(courseCohortId);
    var extras = patch.extras();
    if (extras.price().value() != null && !keys.personalFirst(courseCohortId)) {
      throw invalid(PRICE, "El precio por pregunta lo fija la institución mientras el curso responde con su key");
    }
    if (Boolean.TRUE.equals(extras.studentKeyEnabled().value())
        && !institutions.current().studentKeyAllowed()) {
      throw invalid(STUDENT_KEY, "La institución no permite la key propia del alumno");
    }
    var stored = settings.find(courseCohortId).map(Stored::overrides).orElse(null);
    return update(courseCohortId, patch.mergedWith(stored), actor);
  }

  /** @param courseCohortId curso que vuelve a los valores de la institución
   * @return cómo queda */
  @Transactional
  public CourseSettings reset(UUID courseCohortId) {
    settings.lock(courseCohortId);
    settings.delete(courseCohortId);
    return viewOf(courseCohortId, null);
  }

  private NotebookCourseExtras extrasOf(UUID courseCohortId) {
    return settings.find(courseCohortId).map(stored -> stored.overrides().extras()).orElse(NotebookCourseExtras.NONE);
  }

  private CourseSettings viewOf(UUID courseCohortId, Stored stored) {
    var institution = institutions.current();
    boolean teacherKey = keys.personalFirst(courseCohortId);
    var effective = resolve(institution, stored == null ? null : stored.overrides(), teacherKey);
    var limits = institution.limits();
    var defaults = resolve(institution, null, false);
    var institutionRules = new Rules(institution.reset(), institution.enabled(), institution.studentKeyAllowed(),
        institution.questionPriceCredits());
    return new CourseSettings(stored, effective, defaults.policy(),
        new Ceilings(limits.fileCeilings(), limits.interactionCeilings(), limits.interactionDefaults()),
        institutionRules, uploadLimitBytes);
  }

  /** @param institution lo que fija la institución
   * @param stored lo que fijó el docente, o {@code null}
   * @param teacherKey si el curso responde con la key del docente
   * @return lo que rige; con la key de la institución, dentro de sus máximos */
  Effective resolve(Institution institution, NotebookCoursePolicy.Overrides stored, boolean teacherKey) {
    var limits = institution.limits();
    var extras = stored == null ? NotebookCourseExtras.NONE : stored.extras();
    var interactions = stored == null ? NotebookInteractionRule.Overrides.NONE : stored.interactions();
    InteractionPeriod period = interactions.period() != null ? interactions.period() : institution.reset().period();
    int limit = interactions.limit() != null ? interactions.limit() : limits.interactionDefaults().get(period);
    var files = limits.files().overriddenBy(stored == null ? null : stored.files());
    if (teacherKey) {
      files = new NotebookFileLimits(Math.min(files.maxFileBytes(), uploadLimitBytes), files.maxFiles());
    } else {
      var top = limits.fileCeilings();
      files = new NotebookFileLimits(Math.min(files.maxFileBytes(), top.maxFileBytes()),
          Math.min(files.maxFiles(), top.maxFiles()));
      limit = Math.min(limit, limits.interactionCeilings().get(period));
    }
    var rules = new Rules(extras.schedule(institution.reset(), period), extras.notebookOn(institution.enabled()),
        extras.studentKeyOn(institution.studentKeyAllowed()),
        extras.priceCredits(teacherKey, institution.questionPriceCredits()));
    return new Effective(new NotebookCoursePolicy(files, new NotebookInteractionRule(limit, period)), rules,
        teacherKey);
  }

  private static void requireRange(Number value, long max, String field, long shownMax) {
    if (value != null && (value.longValue() <= 0 || value.longValue() > max)) {
      throw CatalogCodes.unprocessable("El valor de " + field + " tiene que estar entre 1 y " + shownMax,
          field, CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("min", 1, "max", shownMax));
    }
  }

  private static RuntimeException invalid(String field, String detail) {
    return CatalogCodes.unprocessable(detail, field, CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
  }

  /** Cambio que pide el docente; cada campo en {@code null} vuelve al default.
   * @param maxFileBytes tamaño máximo por archivo, en bytes
   * @param maxFiles cantidad máxima de archivos
   * @param interactionLimit interacciones por período
   * @param interactionPeriod cada cuánto se restablecen
   * @param extras reinicio, interruptores y precio */
  public record Change(Long maxFileBytes, Integer maxFiles, Integer interactionLimit,
      InteractionPeriod interactionPeriod, NotebookCourseExtras extras) {
    /** Sin extras: siguen a la institución.
     * @param bytesParam tamaño máximo por archivo, en bytes
     * @param filesParam cantidad máxima de archivos
     * @param limitParam interacciones por período
     * @param periodParam cada cuánto se restablecen */
    public Change(Long bytesParam, Integer filesParam, Integer limitParam, InteractionPeriod periodParam) {
      this(bytesParam, filesParam, limitParam, periodParam, NotebookCourseExtras.NONE);
    }
  }

  /** @param files lo más alto en archivos
   * @param interactions lo más alto en interacciones, por período
   * @param interactionDefaults límite por defecto de cada período */
  public record Ceilings(NotebookFileLimits files, Map<InteractionPeriod, Integer> interactions,
      Map<InteractionPeriod, Integer> interactionDefaults) { }

  /** @param schedule cuándo vuelven a cero las preguntas
   * @param notebookOn si el cuaderno está disponible
   * @param studentKeyOn si el alumno puede usar su propia key
   * @param priceCredits precio por pregunta */
  public record Rules(ResetSchedule schedule, boolean notebookOn, boolean studentKeyOn, long priceCredits) { }

  /** @param policy topes y límite que rigen
   * @param rules reinicio, interruptores y precio que rigen
   * @param teacherKey si el curso responde con la key del docente */
  public record Effective(NotebookCoursePolicy policy, Rules rules, boolean teacherKey) { }

  /** @param stored lo fijado por el docente, o {@code null} si no fijó nada
   * @param effective lo que rige
   * @param defaults topes y límite de la institución
   * @param ceilings lo más alto que se puede fijar con la key de la institución
   * @param institution reinicio, interruptores y precio de la institución
   * @param uploadLimitBytes techo técnico de cada archivo */
  public record CourseSettings(Stored stored, Effective effective, NotebookCoursePolicy defaults,
      Ceilings ceilings, Rules institution, long uploadLimitBytes) { }
}
