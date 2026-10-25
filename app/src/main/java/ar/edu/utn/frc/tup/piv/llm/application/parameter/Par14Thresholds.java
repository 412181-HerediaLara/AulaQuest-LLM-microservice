package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Thresholds;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** PAR-14 publicado por Backoffice: con qué error aprueba una calibración.
 * Versionado como {@link ParameterCache}. Sin valor válido rigen los de
 * siempre (5 y 10) y queda un aviso en el log. */
@Component
public class Par14Thresholds {

  /** Clave con la que Backoffice publica el parámetro. */
  public static final String KEY = "PAR-14";
  /** Tope de un error en puntos. */
  private static final int MAX_POINTS = 100;
  /** Logger de esta clase. */
  private static final Logger LOG =
      LoggerFactory.getLogger(Par14Thresholds.class);
  /** Para leer un valor que llega como texto JSON. */
  private static final ObjectMapper MAPPER = new ObjectMapper();

  /** Último valor aceptado, o nulo si nunca llegó uno válido. */
  private final AtomicReference<Versioned> state;

  /** Sin valor publicado: rigen los umbrales de siempre. */
  public Par14Thresholds() {
    state = new AtomicReference<>();
  }

  /** @param value objeto con {@code average} y {@code dimension}, o su texto
   * @param version versión del evento
   * @return si el valor quedó guardado */
  public boolean update(JsonNode value, long version) {
    Thresholds parsed = parse(value);
    if (parsed == null) {
      LOG.warn("PAR-14 inválido en la versión {}: se ignora y rige {}", version,
          state.get() == null ? "el valor de siempre" : "el último válido");
      return false;
    }
    var fresh = new Versioned(parsed, version);
    var kept = state.accumulateAndGet(fresh, (old, next) ->
        old != null && old.version() >= next.version() ? old : next);
    return fresh.equals(kept);
  }

  /** @return los umbrales publicados, o los de siempre si no hay */
  public Thresholds current() {
    Versioned published = state.get();
    return published == null ? Thresholds.DEFAULT : published.limits();
  }

  /** Como {@link #current}, y avisa en el log si PAR-14 no está disponible.
   * @return los umbrales con los que decidir una corrida */
  public Thresholds forRun() {
    if (state.get() == null) {
      LOG.warn("PAR-14 no disponible: se usan los umbrales de siempre");
    }
    return current();
  }

  private static Thresholds parse(JsonNode value) {
    try {
      JsonNode node = value != null && value.isTextual()
          ? MAPPER.readTree(value.asText()) : value;
      if (node == null || !node.path("average").isNumber()
          || !node.path("dimension").isIntegralNumber()) {
        return null;
      }
      var average = node.get("average").decimalValue();
      int dimension = node.get("dimension").asInt();
      boolean valid = average.signum() >= 0
          && average.compareTo(BigDecimal.valueOf(MAX_POINTS)) <= 0
          && dimension >= 0 && dimension <= MAX_POINTS;
      return valid ? new Thresholds(average, dimension) : null;
    } catch (Exception unreadable) {
      return null;
    }
  }

  /** @param limits umbrales aceptados
   * @param version versión del evento que los trajo */
  private record Versioned(Thresholds limits, long version) { }
}
