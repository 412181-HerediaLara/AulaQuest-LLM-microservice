package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSettingsPatch;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSettingsPatch.Field;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInstitutionPolicy;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Lee el pedido del docente: distingue un campo que no vino de uno en
 * {@code null} y rechaza los campos que no conoce, para que un error de
 * tipeo no responda 200 sin cambiar nada. */
final class NotebookSettingsChange {
  /** Campo del tope de tamaño. */
  private static final String MAX_FILE_MB = "max_file_mb";
  /** Campo del tope de cantidad. */
  private static final String MAX_FILES = "max_files";
  /** Campo del tope de links y notas. */
  private static final String MAX_LINKS_AND_NOTES = "max_links_and_notes";
  /** Campo del límite de interacciones. */
  private static final String INTERACTION_LIMIT = "interaction_limit";
  /** Campo del período de las interacciones. */
  private static final String INTERACTION_PERIOD = "interaction_period";
  /** Campo del día de reinicio. */
  private static final String RESET_DAY = "reset_day";
  /** Campo de la hora de reinicio. */
  private static final String RESET_HOUR = "reset_hour";
  /** Campo de los minutos de reinicio. */
  private static final String RESET_MINUTE = "reset_minute";
  /** Campo del cuaderno disponible. */
  private static final String NOTEBOOK_ENABLED = "notebook_enabled";
  /** Campo de la key del alumno. */
  private static final String STUDENT_KEY_ENABLED = "student_key_enabled";
  /** Campo del tope diario con la key propia. */
  private static final String STUDENT_KEY_DAILY_LIMIT = "student_key_daily_limit";
  /** Última hora del día. */
  private static final int MAX_HOUR = 23;
  /** Último minuto de la hora. */
  private static final int MAX_MINUTE = 59;
  /** Campos que se aceptan. */
  private static final Set<String> KNOWN = Set.of(MAX_FILE_MB, MAX_FILES, MAX_LINKS_AND_NOTES, INTERACTION_LIMIT,
      INTERACTION_PERIOD, RESET_DAY, RESET_HOUR, RESET_MINUTE, NOTEBOOK_ENABLED, STUDENT_KEY_ENABLED,
      STUDENT_KEY_DAILY_LIMIT);

  private NotebookSettingsChange() { }

  /** @param request cuerpo del pedido
   * @return el cambio parcial */
  static NotebookSettingsPatch parse(JsonNode request) {
    if (request == null || !request.isObject()) {
      throw invalid("body", "tiene que ser un objeto JSON");
    }
    request.fieldNames().forEachRemaining(name -> {
      if (!KNOWN.contains(name)) {
        throw invalid(name, "no es un campo de la configuración del cuaderno");
      }
    });
    var extras = new NotebookSettingsPatch.Extras(integer(request, RESET_DAY),
        between(request, RESET_HOUR, MAX_HOUR), between(request, RESET_MINUTE, MAX_MINUTE),
        bool(request, NOTEBOOK_ENABLED), bool(request, STUDENT_KEY_ENABLED), ownKeyDaily(request));
    return new NotebookSettingsPatch(number(request, MAX_FILE_MB), integer(request, MAX_FILES),
        integer(request, INTERACTION_LIMIT), period(request), extras, integer(request, MAX_LINKS_AND_NOTES));
  }

  private static Field<Integer> between(JsonNode request, String field, int max) {
    Field<Integer> raw = integer(request, field);
    if (raw.value() != null && (raw.value() < 0 || raw.value() > max)) {
      throw invalid(field, "tiene que estar entre 0 y " + max + ", o null");
    }
    return raw;
  }

  // El techo real es el de la institución: lo valida el servicio con el curso.
  private static Field<Integer> ownKeyDaily(JsonNode request) {
    Field<Integer> raw = integer(request, STUDENT_KEY_DAILY_LIMIT);
    int max = NotebookInstitutionPolicy.Switches.MAX_STUDENT_KEY_DAILY_LIMIT;
    if (raw.value() != null && (raw.value() < 1 || raw.value() > max)) {
      throw CatalogCodes.unprocessable("El valor de " + STUDENT_KEY_DAILY_LIMIT + " tiene que estar entre 1 y " + max
          + ", o null", STUDENT_KEY_DAILY_LIMIT, CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("min", 1, "max", max));
    }
    return raw;
  }

  private static Field<Boolean> bool(JsonNode request, String field) {
    if (!request.has(field)) {
      return Field.absent();
    }
    JsonNode value = request.get(field);
    if (value.isNull()) {
      return Field.of(null);
    }
    if (!value.isBoolean()) {
      throw invalid(field, "tiene que ser true, false o null");
    }
    return Field.of(value.booleanValue());
  }

  private static Field<Long> number(JsonNode request, String field) {
    if (!request.has(field)) {
      return Field.absent();
    }
    JsonNode value = request.get(field);
    if (value.isNull()) {
      return Field.of(null);
    }
    if (!value.isIntegralNumber() || !value.canConvertToLong()) {
      throw invalid(field, "tiene que ser un entero o null");
    }
    return Field.of(value.longValue());
  }

  private static Field<Integer> integer(JsonNode request, String field) {
    Field<Long> raw = number(request, field);
    Long value = raw.value();
    if (value != null && (value > Integer.MAX_VALUE || value < Integer.MIN_VALUE)) {
      throw invalid(field, "está fuera de rango");
    }
    return new Field<>(raw.present(), value == null ? null : value.intValue());
  }

  private static Field<InteractionPeriod> period(JsonNode request) {
    if (!request.has(INTERACTION_PERIOD)) {
      return Field.absent();
    }
    JsonNode value = request.get(INTERACTION_PERIOD);
    if (value.isNull()) {
      return Field.of(null);
    }
    try {
      return Field.of(InteractionPeriod.valueOf(value.asText().strip().toUpperCase(Locale.ROOT)));
    } catch (IllegalArgumentException unknown) {
      throw CatalogCodes.unprocessable("El valor de interaction_period tiene que ser DAILY, WEEKLY o MONTHLY",
          INTERACTION_PERIOD, CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of(), unknown);
    }
  }

  private static RuntimeException invalid(String field, String detail) {
    return CatalogCodes.unprocessable("El valor de " + field + " " + detail, field,
        CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of());
  }
}
