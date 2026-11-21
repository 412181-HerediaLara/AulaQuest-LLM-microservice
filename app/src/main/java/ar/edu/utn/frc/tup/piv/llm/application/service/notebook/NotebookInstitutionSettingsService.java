package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionSettingsPort.Stored;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInstitutionPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookResetTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Lo que fija el ADMIN del cuaderno para su organización: los valores que
 * rigen en los cursos, los techos de los docentes y el precio por pregunta,
 * siempre debajo de los topes técnicos del servicio. */
@Service
public class NotebookInstitutionSettingsService {
  /** Campo de las preguntas por período. */
  static final String QUESTIONS_LIMIT = "questions.limit";
  /** Campo de los archivos por alumno. */
  static final String MAX_FILES = "files.max_files";
  /** Campo del tamaño de cada archivo. */
  static final String MAX_FILE_MB = "files.max_file_mb";
  /** Campo del precio. */
  static final String PRICE = "price_credits";
  /** Campo del techo de archivos del docente. */
  static final String TEACHER_MAX_FILES = "teacher_limits.max_files";
  /** Campo del techo de tamaño del docente. */
  static final String TEACHER_MAX_FILE_MB = "teacher_limits.max_file_mb";
  /** Prefijo del techo de preguntas del docente. */
  static final String TEACHER_QUESTIONS = "teacher_limits.questions.";
  /** Tope técnico de preguntas por período. */
  static final int MAX_QUESTIONS = 100_000;
  /** Tope técnico de archivos por alumno. */
  static final int MAX_FILES_TECHNICAL = 500;
  /** Tope técnico del precio por pregunta. */
  static final long MAX_PRICE = 1_000_000L;

  /** Lo guardado por organización. */
  private final NotebookInstitutionSettingsPort settings;
  /** Valores del servicio y tope del multipart. */
  private final NotebookInstitutionDefaults defaults;

  /** @param settingsParam lo guardado por organización
   * @param defaultsParam valores del servicio y tope del multipart */
  public NotebookInstitutionSettingsService(NotebookInstitutionSettingsPort settingsParam,
      NotebookInstitutionDefaults defaultsParam) {
    this.settings = settingsParam;
    this.defaults = defaultsParam;
  }

  /** @param organizationId organización del ADMIN
   * @return lo que rige, lo guardado y los topes */
  public InstitutionSettings view(UUID organizationId) {
    return viewOf(organizationId, settings.find(organizationId).orElse(null));
  }

  /** Reemplaza todo lo guardado de la organización.
   * @param organizationId organización del ADMIN
   * @param change lo nuevo, completo
   * @param actor ADMIN que lo cambia
   * @return cómo queda */
  public InstitutionSettings update(UUID organizationId, Change change, UUID actor) {
    var teacher = change.teacherLimits();
    long technicalBytes = defaults.technicalFileBytes();
    requireAtMost(teacher.files().maxFiles(), MAX_FILES_TECHNICAL, TEACHER_MAX_FILES, MAX_FILES_TECHNICAL);
    requireAtMost(teacher.files().maxFileBytes(), technicalBytes, TEACHER_MAX_FILE_MB, mb(technicalBytes));
    for (var ceiling : teacher.questions().entrySet()) {
      requireAtMost(ceiling.getValue(), MAX_QUESTIONS, TEACHER_QUESTIONS + ceiling.getKey().name()
          .toLowerCase(Locale.ROOT), MAX_QUESTIONS);
    }
    var rule = change.questions();
    requireAtMost(rule.limit(), teacher.questions().get(rule.period()), QUESTIONS_LIMIT,
        teacher.questions().get(rule.period()));
    requireAtMost(change.files().maxFiles(), teacher.files().maxFiles(), MAX_FILES, teacher.files().maxFiles());
    requireAtMost(change.files().maxFileBytes(), teacher.files().maxFileBytes(), MAX_FILE_MB,
        teacher.files().maxFileMb());
    requireAtMost(change.priceCredits(), MAX_PRICE, PRICE, MAX_PRICE);
    var bounds = new NotebookInstitutionPolicy.Bounds(teacher.files(), teacher.questions(),
        defaults.interactionDefaults(rule, teacher.questions()));
    var policy = new NotebookInstitutionPolicy(change.switches(), new NotebookCoursePolicy(change.files(), rule),
        change.reset(), bounds, change.priceCredits());
    return viewOf(organizationId, settings.save(organizationId, policy, actor));
  }

  private InstitutionSettings viewOf(UUID organizationId, Stored stored) {
    var current = stored == null ? defaults.fallback() : stored.policy();
    return new InstitutionSettings(current, stored, defaults.fallback(),
        new Technical(defaults.technicalFileBytes(), MAX_FILES_TECHNICAL, MAX_QUESTIONS, MAX_PRICE),
        settings.customizedCourses(organizationId));
  }

  private static long mb(long bytes) {
    return bytes / NotebookFileLimits.BYTES_PER_MB;
  }

  private static void requireAtMost(long value, long max, String field, long shownMax) {
    if (value > max) {
      throw CatalogCodes.unprocessable("El valor de " + field + " no puede pasar " + shownMax, field,
          CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("max", shownMax));
    }
  }

  /** Lo que pide el ADMIN, ya leído y con cada valor en su rango.
   * @param switches cuaderno y key propia del alumno
   * @param questions preguntas por período
   * @param reset día y hora del reinicio
   * @param files archivos por alumno y tamaño de cada uno
   * @param priceCredits créditos por pregunta; 0 es gratis
   * @param teacherLimits techos de los docentes */
  public record Change(NotebookInstitutionPolicy.Switches switches, NotebookInteractionRule questions,
      NotebookResetTime reset, NotebookFileLimits files, long priceCredits, TeacherLimits teacherLimits) { }

  /** @param files techo de archivos
   * @param questions techo de preguntas de cada período */
  public record TeacherLimits(NotebookFileLimits files, Map<InteractionPeriod, Integer> questions) {
    /** Copia defensiva. */
    public TeacherLimits {
      questions = Map.copyOf(questions);
    }
  }

  /** @param maxFileBytes tamaño más alto por el multipart
   * @param maxFiles archivos más altos
   * @param maxQuestions preguntas por período más altas
   * @param maxPrice precio más alto */
  public record Technical(long maxFileBytes, int maxFiles, int maxQuestions, long maxPrice) { }

  /** @param current lo que rige en la organización
   * @param stored lo guardado, o {@code null} si rigen los valores del servicio
   * @param serviceDefaults valores del servicio
   * @param technical topes técnicos
   * @param customizedCourses cursos con valores propios del docente */
  public record InstitutionSettings(NotebookInstitutionPolicy current, Stored stored,
      NotebookInstitutionPolicy serviceDefaults, Technical technical, List<UUID> customizedCourses) {
    /** Copia defensiva. */
    public InstitutionSettings {
      customizedCourses = List.copyOf(customizedCourses);
    }
  }
}
