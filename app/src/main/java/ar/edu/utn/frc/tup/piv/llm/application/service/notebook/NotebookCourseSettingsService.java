package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort.Stored;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCourseExtras;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInstitutionPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookResetTime;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** El cuaderno de cada curso. Con la key de la institución rige todo lo que
 * fija el ADMIN y el docente no cambia nada; con la key del docente, él fija
 * lo que quiera, partiendo de lo del ADMIN y sin más techo que el de subida. */
@Service
public class NotebookCourseSettingsService {
  /** Campo del tope de tamaño en el pedido. */
  static final String MAX_FILE_MB = "max_file_mb";
  /** Campo del tope de cantidad en el pedido. */
  static final String MAX_FILES = "max_files";
  /** Campo del tope de links y notas en el pedido. */
  static final String MAX_LINKS_AND_NOTES = "max_links_and_notes";
  /** Campo del límite de interacciones en el pedido. */
  static final String INTERACTION_LIMIT = "interaction_limit";
  /** Campo del día de reinicio en el pedido. */
  static final String RESET_DAY = "reset_day";
  /** Campo de la key del alumno en el pedido. */
  static final String STUDENT_KEY = "student_key_enabled";
  /** Campo del tope diario con la key propia en el pedido. */
  static final String STUDENT_KEY_DAILY_LIMIT = "student_key_daily_limit";
  /** Campo que dice con qué key responde el curso. */
  static final String ANSWERS_WITH = "answers_with";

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
    return resolve(institutions.forCourse(courseCohortId), stored, teacherKey(courseCohortId));
  }

  /** @param courseCohortId curso
   * @return si el cuaderno está disponible en el curso */
  public boolean notebookOn(UUID courseCohortId) {
    return effective(courseCohortId).rules().notebookOn();
  }

  /** @param courseCohortId curso
   * @return si el alumno puede usar su propia key en el cuaderno del curso */
  public boolean studentKeyOn(UUID courseCohortId) {
    return effective(courseCohortId).rules().studentKeyOn();
  }

  /** @param courseCohortId curso
   * @return lo fijado, lo que rige, lo de la institución y los máximos */
  public CourseSettings view(UUID courseCohortId) {
    return viewOf(courseCohortId, settings.find(courseCohortId).orElse(null), teacherKey(courseCohortId));
  }

  /** Reemplaza todo lo fijado; solo con la key del docente.
   * @param courseCohortId curso
   * @param change lo nuevo; cada campo en {@code null} toma lo de la institución
   * @param actor docente que lo cambia
   * @return cómo queda */
  @Transactional
  public CourseSettings update(UUID courseCohortId, Change change, UUID actor) {
    lockWithTeacherKey(courseCohortId);
    requireOwnKeyDaily(courseCohortId, change.extras().studentKeyDailyLimit());
    return save(courseCohortId, change, actor);
  }

  // Valida y guarda; quien llama ya comprobó la key del docente.
  private CourseSettings save(UUID courseCohortId, Change change, UUID actor) {
    requireRange(change.maxFileBytes(), uploadLimitBytes, MAX_FILE_MB, uploadLimitBytes / NotebookFileLimits.BYTES_PER_MB);
    requireRange(change.maxFiles(), Integer.MAX_VALUE, MAX_FILES, Integer.MAX_VALUE);
    requireRange(change.maxLinksAndNotes(), Integer.MAX_VALUE, MAX_LINKS_AND_NOTES, Integer.MAX_VALUE);
    requireRange(change.interactionLimit(), Integer.MAX_VALUE, INTERACTION_LIMIT, Integer.MAX_VALUE);
    var extras = change.extras();
    if (extras.resetDay() != null && !dayFits(extras.resetDay(), change.interactionPeriod())) {
      throw invalid(RESET_DAY, "El valor de reset_day no corresponde al período fijado en interaction_period");
    }
    if (Boolean.TRUE.equals(extras.studentKeyEnabled())
        && !institutions.forCourse(courseCohortId).switches().studentKeyAllowed()) {
      throw invalid(STUDENT_KEY, "La institución no permite la key propia del alumno");
    }
    var overrides = new NotebookCoursePolicy.Overrides(
        new NotebookFileLimits.Overrides(change.maxFileBytes(), change.maxFiles(), change.maxLinksAndNotes()),
        new NotebookInteractionRule.Overrides(change.interactionLimit(), change.interactionPeriod()), extras);
    return viewOf(courseCohortId, settings.save(courseCohortId, overrides, actor), true);
  }

  /** Lee, combina y guarda bajo el mismo lock: dos cambios a la vez no se pisan.
   * @param courseCohortId curso
   * @param patch lo que cambia; lo que no viene se conserva
   * @param actor docente que lo cambia
   * @return cómo queda */
  @Transactional
  public CourseSettings patch(UUID courseCohortId, NotebookSettingsPatch patch, UUID actor) {
    lockWithTeacherKey(courseCohortId);
    // Solo se valida el tope si viene: uno guardado sobre un techo que el ADMIN
    // bajó se conserva y al aplicarlo rige el de la organización.
    var asked = patch.extras().studentKeyDailyLimit();
    if (asked.present()) {
      requireOwnKeyDaily(courseCohortId, asked.value());
    }
    var stored = settings.find(courseCohortId).map(Stored::overrides).orElse(null);
    return save(courseCohortId, patch.mergedWith(stored), actor);
  }

  private void requireOwnKeyDaily(UUID courseCohortId, Integer value) {
    if (value != null) {
      int ceiling = Math.min(NotebookInstitutionPolicy.Switches.MAX_STUDENT_KEY_DAILY_LIMIT,
          institutions.forCourse(courseCohortId).switches().studentKeyDailyLimit());
      requireRange(value, ceiling, STUDENT_KEY_DAILY_LIMIT, ceiling);
    }
  }

  /** @param courseCohortId curso que vuelve a los valores de la institución
   * @return cómo queda */
  @Transactional
  public CourseSettings reset(UUID courseCohortId) {
    settings.lock(courseCohortId);
    settings.delete(courseCohortId);
    return viewOf(courseCohortId, null, teacherKey(courseCohortId));
  }

  /** Con qué key responde el curso, o si la política corta la función. */
  public enum CourseKey {
    /** La key personal del docente: él fija lo que quiera. */
    TEACHER,
    /** La key de la institución: rige lo que fija el ADMIN. */
    INSTITUTION,
    /** La política corta el agente: no se puede cambiar nada. */
    CUT
  }

  /** @param courseCohortId curso
   * @return con qué key responde hoy el curso */
  public CourseKey courseKeyOf(UUID courseCohortId) {
    return courseKey(courseCohortId);
  }

  private boolean teacherKey(UUID courseCohortId) {
    return courseKey(courseCohortId) == CourseKey.TEACHER;
  }

  // Las reglas del cuaderno son del curso: la key del uso agent se busca
  // siempre con la atribución del curso, sin alumno, dentro o fuera de una
  // llamada. El tope de un alumno solo decide por qué key sale su llamada, no
  // la ventana ni los topes. Un corte de la política no responde con la key
  // del docente: lo informa el chat, no los límites del cuaderno.
  private CourseKey courseKey(UUID courseCohortId) {
    try {
      return AiCallScope.with(new AiCallAttribution(AiCallDomain.AGENT, courseCohortId, null),
          () -> keys.personalFirst(courseCohortId)) ? CourseKey.TEACHER : CourseKey.INSTITUTION;
    } catch (FunctionUnavailableException cut) {
      return CourseKey.CUT;
    }
  }

  // Antes del lock, para no tomarlo con la key de la institución; bajo el
  // lock otra vez: si la key se desactivó mientras esperaba, no se guarda.
  private void lockWithTeacherKey(UUID courseCohortId) {
    requireTeacherKey(courseCohortId);
    settings.lock(courseCohortId);
    requireTeacherKey(courseCohortId);
  }

  private void requireTeacherKey(UUID courseCohortId) {
    var key = courseKey(courseCohortId);
    if (key == CourseKey.CUT) {
      throw invalid(ANSWERS_WITH, "La política del curso tiene cortado el agente (apagado, o solo con la key"
          + " del docente sin una activa): rige lo que fija el ADMIN y no se puede cambiar");
    }
    if (key == CourseKey.INSTITUTION) {
      throw invalid(ANSWERS_WITH,
          "El curso responde con la key de la institución: rige lo que fija el ADMIN y no se puede cambiar");
    }
  }

  private CourseSettings viewOf(UUID courseCohortId, Stored stored, boolean teacherKey) {
    var institution = institutions.forCourse(courseCohortId);
    var effective = resolve(institution, stored == null ? null : stored.overrides(), teacherKey);
    var bounds = institution.bounds();
    var institutionRules = new Rules(institution.reset(), institution.switches().notebookEnabled(),
        institution.switches().studentKeyAllowed(), institution.switches().studentKeyDailyLimit());
    return new CourseSettings(stored, effective, institution.defaults(),
        new Ceilings(bounds.fileCeiling(), bounds.interactionCeilings(), bounds.interactionDefaults()),
        institutionRules, uploadLimitBytes);
  }

  /** @param institution lo que fija la institución
   * @param stored lo que fijó el docente, o {@code null}
   * @param teacherKey si el curso responde con la key del docente
   * @return lo que rige: con la key de la institución, solo lo suyo */
  Effective resolve(NotebookInstitutionPolicy institution, NotebookCoursePolicy.Overrides stored,
      boolean teacherKey) {
    var switches = institution.switches();
    var defaults = institution.defaults();
    var institutionPeriod = defaults.interactions().period();
    if (!teacherKey || stored == null) {
      var rules = new Rules(institution.reset(), switches.notebookEnabled(), switches.studentKeyAllowed(),
          switches.studentKeyDailyLimit());
      // SDD 22 (Q11): con la key de la institución el docente puede bajar el
      // tope de archivos, nunca subirlo.
      Integer lowered = stored == null ? null : stored.files().maxFiles();
      if (!teacherKey && lowered != null && lowered < defaults.files().maxFiles()) {
        return new Effective(new NotebookCoursePolicy(defaults.files().withMaxFiles(lowered),
            defaults.interactions()), rules, false);
      }
      return new Effective(defaults, rules, teacherKey);
    }
    var extras = stored.extras();
    var interactions = stored.interactions();
    InteractionPeriod period = interactions.period() != null ? interactions.period() : institutionPeriod;
    int limit = interactions.limit() != null ? interactions.limit()
        : institution.bounds().interactionDefaults().get(period);
    var files = defaults.files().overriddenBy(stored.files());
    files = files.withMaxFileBytes(Math.min(files.maxFileBytes(), uploadLimitBytes));
    var rules = new Rules(extras.reset(institution.reset(), institutionPeriod, period),
        extras.notebookOn(switches.notebookEnabled()), extras.studentKeyOn(switches.studentKeyAllowed()),
        extras.ownKeyDailyOn(switches.studentKeyDailyLimit()));
    return new Effective(new NotebookCoursePolicy(files, new NotebookInteractionRule(limit, period)), rules, true);
  }

  private static boolean dayFits(int day, InteractionPeriod period) {
    return period != null && day >= NotebookResetTime.LAST_DAY && day <= NotebookResetTime.MAX_MONTH_DAY
        && new NotebookResetTime(day, 0, 0).fits(period);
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

  // Cambio del docente: cada campo en null toma lo institucional.
  /** @param maxFileBytes tamaño máximo por archivo, en bytes
   * @param maxFiles cantidad máxima de archivos
   * @param interactionLimit interacciones por período
   * @param interactionPeriod cada cuánto se restablecen
   * @param extras reinicio e interruptores
   * @param maxLinksAndNotes cantidad máxima de links, videos y notas */
  public record Change(Long maxFileBytes, Integer maxFiles, Integer interactionLimit,
      InteractionPeriod interactionPeriod, NotebookCourseExtras extras, Integer maxLinksAndNotes) {
    /** Sin tope propio de links y notas.
     * @param bytesParam tamaño máximo por archivo, en bytes
     * @param filesParam cantidad máxima de archivos
     * @param limitParam interacciones por período
     * @param periodParam cada cuánto se restablecen
     * @param extrasParam reinicio e interruptores */
    public Change(Long bytesParam, Integer filesParam, Integer limitParam, InteractionPeriod periodParam,
        NotebookCourseExtras extrasParam) {
      this(bytesParam, filesParam, limitParam, periodParam, extrasParam, null);
    }

    /** Sin extras: toman lo de la institución.
     * @param bytesParam tamaño máximo por archivo, en bytes
     * @param filesParam cantidad máxima de archivos
     * @param limitParam interacciones por período
     * @param periodParam cada cuánto se restablecen */
    public Change(Long bytesParam, Integer filesParam, Integer limitParam, InteractionPeriod periodParam) {
      this(bytesParam, filesParam, limitParam, periodParam, NotebookCourseExtras.NONE);
    }
  }

  /** @param files lo más alto en archivos que fija el ADMIN
   * @param interactions lo más alto en interacciones, por período
   * @param interactionDefaults límite por defecto de cada período */
  public record Ceilings(NotebookFileLimits files, Map<InteractionPeriod, Integer> interactions,
      Map<InteractionPeriod, Integer> interactionDefaults) { }

  /** @param reset día y hora en que vuelven a cero las preguntas
   * @param notebookOn si el cuaderno está disponible
   * @param studentKeyOn si el alumno puede usar su propia key
   * @param studentKeyDailyLimit tope diario de interacciones con la key propia */
  public record Rules(NotebookResetTime reset, boolean notebookOn, boolean studentKeyOn, int studentKeyDailyLimit) {
    /** Con el tope diario por defecto con la key propia.
     * @param resetParam día y hora en que vuelven a cero las preguntas
     * @param notebookParam si el cuaderno está disponible
     * @param studentKeyParam si el alumno puede usar su propia key */
    public Rules(NotebookResetTime resetParam, boolean notebookParam, boolean studentKeyParam) {
      this(resetParam, notebookParam, studentKeyParam,
          NotebookInstitutionPolicy.Switches.DEFAULT_STUDENT_KEY_DAILY_LIMIT);
    }
  }

  /** @param policy topes y límite que rigen
   * @param rules reinicio e interruptores que rigen
   * @param teacherKey si el curso responde con la key del docente */
  public record Effective(NotebookCoursePolicy policy, Rules rules, boolean teacherKey) { }

  /** @param stored lo fijado por el docente, o {@code null} si no fijó nada
   * @param effective lo que rige
   * @param defaults topes y límite de la institución
   * @param ceilings los máximos del ADMIN, como referencia
   * @param institution reinicio e interruptores de la institución
   * @param uploadLimitBytes techo técnico de cada archivo */
  public record CourseSettings(Stored stored, Effective effective, NotebookCoursePolicy defaults,
      Ceilings ceilings, Rules institution, long uploadLimitBytes) { }
}
