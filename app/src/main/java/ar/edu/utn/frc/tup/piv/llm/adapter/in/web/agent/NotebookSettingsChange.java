package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService.Change;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Locale;
import java.util.Map;

/** Arma el cambio del docente sobre lo que ya fijó: un campo que no viene se
 * conserva, uno en {@code null} vuelve al default y uno con valor lo reemplaza. */
final class NotebookSettingsChange {
  /** Campo del tope de tamaño. */
  private static final String MAX_FILE_MB = "max_file_mb";
  /** Campo del tope de cantidad. */
  private static final String MAX_FILES = "max_files";
  /** Campo del límite de interacciones. */
  private static final String INTERACTION_LIMIT = "interaction_limit";
  /** Campo del período de las interacciones. */
  private static final String INTERACTION_PERIOD = "interaction_period";

  private NotebookSettingsChange() { }

  /** @param stored lo fijado hasta ahora, o {@code null}
   * @param request cuerpo del pedido
   * @return el cambio completo */
  static Change merge(NotebookCoursePolicy.Overrides stored, JsonNode request) {
    if (request == null || !request.isObject()) {
      throw CatalogCodes.unprocessable("El cuerpo tiene que ser un objeto JSON", "body",
          CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of());
    }
    var files = stored == null ? new NotebookFileLimits.Overrides(null, null) : stored.files();
    var interactions = stored == null ? NotebookInteractionRule.Overrides.NONE : stored.interactions();
    Long storedMb = files.maxFileBytes() == null ? null : files.maxFileBytes() / NotebookFileLimits.BYTES_PER_MB;
    Long mb = request.has(MAX_FILE_MB) ? number(request, MAX_FILE_MB) : storedMb;
    Long count = request.has(MAX_FILES) ? number(request, MAX_FILES) : toLong(files.maxFiles());
    Long limit = request.has(INTERACTION_LIMIT) ? number(request, INTERACTION_LIMIT) : toLong(interactions.limit());
    InteractionPeriod period = request.has(INTERACTION_PERIOD) ? period(request.get(INTERACTION_PERIOD))
        : interactions.period();
    Long bytes = !request.has(MAX_FILE_MB) ? files.maxFileBytes()
        : mb == null ? null : mb * NotebookFileLimits.BYTES_PER_MB;
    return new Change(bytes, toInt(count, MAX_FILES), toInt(limit, INTERACTION_LIMIT), period);
  }

  private static Long number(JsonNode request, String field) {
    JsonNode value = request.get(field);
    if (value.isNull()) {
      return null;
    }
    if (!value.canConvertToLong() || !value.isIntegralNumber()) {
      throw invalid(field, "tiene que ser un entero o null");
    }
    return value.longValue();
  }

  private static Integer toInt(Long value, String field) {
    if (value == null) {
      return null;
    }
    if (value > Integer.MAX_VALUE || value < Integer.MIN_VALUE) {
      throw invalid(field, "está fuera de rango");
    }
    return value.intValue();
  }

  private static Long toLong(Integer value) {
    return value == null ? null : value.longValue();
  }

  private static InteractionPeriod period(JsonNode value) {
    if (value.isNull()) {
      return null;
    }
    try {
      return InteractionPeriod.valueOf(value.asText().strip().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException unknown) {
      throw CatalogCodes.unprocessable("El valor de " + INTERACTION_PERIOD + " tiene que ser DAILY, WEEKLY o MONTHLY",
          INTERACTION_PERIOD, CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of(), unknown);
    }
  }

  private static RuntimeException invalid(String field, String detail) {
    return CatalogCodes.unprocessable("El valor de " + field + " " + detail, field,
        CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of());
  }
}
