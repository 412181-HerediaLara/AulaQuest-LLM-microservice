package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSettingsPatch;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSettingsPatch.Field;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Lee el pedido del docente: distingue un campo que no vino de uno en
 * {@code null} y rechaza los campos que no conoce, para que un error de
 * tipeo no responda 200 sin cambiar nada. */
final class NotebookSettingsChange {
  /** Campo del tope de tamaño. */
  private static final String MAX_FILE_MB = "max_file_mb";
  /** Campo del tope de cantidad. */
  private static final String MAX_FILES = "max_files";
  /** Campo del límite de interacciones. */
  private static final String INTERACTION_LIMIT = "interaction_limit";
  /** Campo del período de las interacciones. */
  private static final String INTERACTION_PERIOD = "interaction_period";
  /** Campo del día de reinicio. */
  private static final String RESET_DAY = "reset_day";
  /** Campo de la hora de reinicio. */
  private static final String RESET_TIME = "reset_time";
  /** Campo del cuaderno disponible. */
  private static final String NOTEBOOK_ENABLED = "notebook_enabled";
  /** Campo de la key del alumno. */
  private static final String STUDENT_KEY_ENABLED = "student_key_enabled";
  /** Campo del precio por pregunta. */
  private static final String PRICE = "question_price_credits";
  /** Hora de reinicio: HH:mm de 00:00 a 23:59. */
  private static final Pattern TIME = Pattern.compile("([01]\\d|2[0-3]):([0-5]\\d)");
  /** Minutos de una hora. */
  private static final int MINUTES_PER_HOUR = 60;
  /** Campos que se aceptan. */
  private static final Set<String> KNOWN = Set.of(MAX_FILE_MB, MAX_FILES, INTERACTION_LIMIT, INTERACTION_PERIOD,
      RESET_DAY, RESET_TIME, NOTEBOOK_ENABLED, STUDENT_KEY_ENABLED, PRICE);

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
    var extras = new NotebookSettingsPatch.Extras(integer(request, RESET_DAY), resetTime(request),
        bool(request, NOTEBOOK_ENABLED), bool(request, STUDENT_KEY_ENABLED), priceField(request));
    return new NotebookSettingsPatch(number(request, MAX_FILE_MB), integer(request, MAX_FILES),
        integer(request, INTERACTION_LIMIT), period(request), extras);
  }

  private static Field<Integer> resetTime(JsonNode request) {
    if (!request.has(RESET_TIME)) {
      return Field.absent();
    }
    JsonNode value = request.get(RESET_TIME);
    if (value.isNull()) {
      return Field.of(null);
    }
    Matcher matcher = TIME.matcher(value.isTextual() ? value.asText().strip() : "");
    if (!matcher.matches()) {
      throw invalid(RESET_TIME, "tiene que ser una hora HH:mm entre 00:00 y 23:59, o null");
    }
    return Field.of(Integer.parseInt(matcher.group(1)) * MINUTES_PER_HOUR + Integer.parseInt(matcher.group(2)));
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

  private static Field<Integer> priceField(JsonNode request) {
    Field<Integer> raw = integer(request, PRICE);
    if (raw.value() != null && raw.value() < 0) {
      throw invalid(PRICE, "no puede ser negativo");
    }
    return raw;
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
