package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookInstitutionSettingsService.Change;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookInstitutionSettingsService.TeacherLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInstitutionPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookResetTime;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Lee el pedido del ADMIN: todos los campos son obligatorios y uno que no se
 * conoce responde 400, para que un error de tipeo no guarde un valor viejo. */
final class NotebookInstitutionRequest {
  /** Campo del interruptor del cuaderno. */
  static final String NOTEBOOK_ENABLED = "notebook_enabled";
  /** Campo del interruptor de la key propia. */
  static final String STUDENT_KEY_ENABLED = "student_key_enabled";
  /** Bloque de las preguntas. */
  static final String QUESTIONS = "questions";
  /** Bloque de los archivos. */
  static final String FILES_FIELD = "files";
  /** Bloque de los techos del docente. */
  static final String TEACHER_LIMITS = "teacher_limits";
  /** Campo del período. */
  static final String PERIOD_FIELD = "period";
  /** Campo del límite. */
  static final String LIMIT = "limit";
  /** Campo del día del reinicio. */
  static final String RESET_DAY = "reset_day";
  /** Campo de la hora del reinicio. */
  static final String RESET_HOUR = "reset_hour";
  /** Campo de los minutos del reinicio. */
  static final String RESET_MINUTE = "reset_minute";
  /** Campo del tope diario con la key propia, optativo. */
  static final String STUDENT_KEY_DAILY_LIMIT = "student_key_daily_limit";
  /** Campo de la cantidad de archivos. */
  static final String MAX_FILES = "max_files";
  /** Campo del tamaño de cada archivo. */
  static final String MAX_FILE_MB = "max_file_mb";
  /** Campo de la cantidad de links y notas. */
  static final String MAX_LINKS_AND_NOTES = "max_links_and_notes";
  /** Separador de los nombres de campo anidados. */
  private static final String DOT = ".";
  /** Última hora del día. */
  private static final int MAX_HOUR = 23;
  /** Último minuto de la hora. */
  private static final int MAX_MINUTE = 59;
  /** Tope de MB que se lee, para no desbordar los bytes. */
  private static final long MAX_MB = 1_000_000L;
  /** Días de la semana. */
  private static final int WEEK_DAYS = 7;

  private NotebookInstitutionRequest() { }

  /** @param request cuerpo del pedido
   * @return lo pedido, con cada valor en su rango */
  static Change parse(JsonNode request) {
    object(request, "body", Set.of(NOTEBOOK_ENABLED, STUDENT_KEY_ENABLED, QUESTIONS, FILES_FIELD, TEACHER_LIMITS));
    var switches = new NotebookInstitutionPolicy.Switches(bool(request, NOTEBOOK_ENABLED),
        bool(request, STUDENT_KEY_ENABLED));
    JsonNode questions = request.get(QUESTIONS);
    object(questions, QUESTIONS, Set.of(PERIOD_FIELD, LIMIT, RESET_DAY, RESET_HOUR, RESET_MINUTE,
        STUDENT_KEY_DAILY_LIMIT));
    InteractionPeriod period = period(questions.get(PERIOD_FIELD), QUESTIONS + DOT + PERIOD_FIELD);
    var rule = new NotebookInteractionRule(positive(questions, QUESTIONS, LIMIT), period);
    var reset = reset(questions, period);
    var files = files(request.get(FILES_FIELD), FILES_FIELD);
    JsonNode teacher = request.get(TEACHER_LIMITS);
    object(teacher, TEACHER_LIMITS, Set.of(QUESTIONS, MAX_FILES, MAX_FILE_MB, MAX_LINKS_AND_NOTES));
    var teacherFiles = files(teacher, TEACHER_LIMITS);
    return new Change(switches, rule, reset, files,
        new TeacherLimits(teacherFiles, ceilings(teacher.get(QUESTIONS))), ownKeyDaily(questions));
  }

  // Optativo: si no viene, se conserva el que rige.
  private static Integer ownKeyDaily(JsonNode questions) {
    if (!questions.has(STUDENT_KEY_DAILY_LIMIT)) {
      return null;
    }
    return (int) range(questions, QUESTIONS + DOT + STUDENT_KEY_DAILY_LIMIT, STUDENT_KEY_DAILY_LIMIT, 1,
        NotebookInstitutionPolicy.Switches.MAX_STUDENT_KEY_DAILY_LIMIT);
  }

  private static NotebookResetTime reset(JsonNode questions, InteractionPeriod period) {
    String prefix = QUESTIONS + DOT;
    int hour = (int) range(questions, prefix + RESET_HOUR, RESET_HOUR, 0, MAX_HOUR);
    int minute = (int) range(questions, prefix + RESET_MINUTE, RESET_MINUTE, 0, MAX_MINUTE);
    JsonNode day = questions.get(RESET_DAY);
    if (period == InteractionPeriod.DAILY) {
      if (day == null) {
        throw required(prefix + RESET_DAY, "es obligatorio (null con DAILY)");
      }
      if (!day.isNull()) {
        throw outOfRange(prefix + RESET_DAY, "tiene que ser null si se reinicia cada día", Map.of());
      }
      return new NotebookResetTime(null, hour, minute);
    }
    int max = period == InteractionPeriod.WEEKLY ? WEEK_DAYS : NotebookResetTime.MAX_MONTH_DAY;
    int min = period == InteractionPeriod.WEEKLY ? 1 : NotebookResetTime.LAST_DAY;
    return new NotebookResetTime((int) range(questions, prefix + RESET_DAY, RESET_DAY, min, max), hour, minute);
  }

  private static NotebookFileLimits files(JsonNode block, String name) {
    if (FILES_FIELD.equals(name)) {
      object(block, name, Set.of(MAX_FILES, MAX_FILE_MB, MAX_LINKS_AND_NOTES));
    }
    int maxFiles = positive(block, name, MAX_FILES);
    long mb = range(block, name + DOT + MAX_FILE_MB, MAX_FILE_MB, 1, MAX_MB);
    int maxLinksAndNotes = positive(block, name, MAX_LINKS_AND_NOTES);
    return new NotebookFileLimits(mb * NotebookFileLimits.BYTES_PER_MB, maxFiles, maxLinksAndNotes);
  }

  private static Map<InteractionPeriod, Integer> ceilings(JsonNode block) {
    String name = TEACHER_LIMITS + DOT + QUESTIONS;
    object(block, name, Set.of("daily", "weekly", "monthly"));
    var values = new EnumMap<InteractionPeriod, Integer>(InteractionPeriod.class);
    for (InteractionPeriod period : InteractionPeriod.values()) {
      values.put(period, positive(block, name, period.name().toLowerCase(Locale.ROOT)));
    }
    return values;
  }

  private static void object(JsonNode node, String name, Set<String> known) {
    if (node == null || !node.isObject()) {
      throw outOfRange(name, "tiene que ser un objeto JSON", Map.of());
    }
    node.fieldNames().forEachRemaining(field -> {
      if (!known.contains(field)) {
        throw CatalogCodes.invalid("El campo " + field + " de " + name + " no se acepta", field,
            CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
      }
    });
  }

  private static boolean bool(JsonNode node, String field) {
    JsonNode value = node.get(field);
    if (value == null || !value.isBoolean()) {
      throw required(field, "tiene que ser true o false");
    }
    return value.booleanValue();
  }

  private static InteractionPeriod period(JsonNode value, String field) {
    if (value == null || !value.isTextual()) {
      throw required(field, "tiene que ser DAILY, WEEKLY o MONTHLY");
    }
    try {
      return InteractionPeriod.valueOf(value.asText().strip().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException unknown) {
      throw CatalogCodes.unprocessable("El valor de " + field + " tiene que ser DAILY, WEEKLY o MONTHLY", field,
          CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of(), unknown);
    }
  }

  private static int positive(JsonNode node, String prefix, String field) {
    return (int) range(node, prefix + DOT + field, field, 1, Integer.MAX_VALUE);
  }

  private static long range(JsonNode node, String path, String field, long min, long max) {
    JsonNode value = node.get(field);
    if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) {
      throw required(path, "tiene que ser un entero");
    }
    long number = value.longValue();
    if (number < min || number > max) {
      throw outOfRange(path, "tiene que estar entre " + min + " y " + max, Map.of("min", min, "max", max));
    }
    return number;
  }

  private static RuntimeException required(String field, String detail) {
    return CatalogCodes.unprocessable("El valor de " + field + " " + detail, field,
        CatalogCodes.VALIDATION_REQUIRED, Map.of());
  }

  private static RuntimeException outOfRange(String field, String detail, Map<String, Object> params) {
    return CatalogCodes.unprocessable("El valor de " + field + " " + detail, field,
        CatalogCodes.VALIDATION_OUT_OF_RANGE, params);
  }
}
