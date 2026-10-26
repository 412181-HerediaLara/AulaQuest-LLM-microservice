package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ParameterSourcePort;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Thresholds;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** PAR-14 de Backoffice: con qué error aprueba una calibración.
 * Se lee por HTTP la primera vez y cada 10 minutos; un evento lo actualiza
 * al instante. Si Backoffice no responde rigen los de siempre (5 y 10), con
 * un aviso en el log, y se reintenta al minuto. */
@Component
public class Par14Thresholds {

  /** Clave con la que Backoffice publica el parámetro. */
  public static final String KEY = "PAR-14";
  /** Cuánto vale una lectura antes de volver a pedirla. */
  private static final Duration TTL = Duration.ofMinutes(10);
  /** Espera tras una lectura fallida, para no insistir en cada uso. */
  private static final Duration RETRY = Duration.ofMinutes(1);
  /** Tope de un error en puntos. */
  private static final int MAX_POINTS = 100;
  /** Logger de esta clase. */
  private static final Logger LOG =
      LoggerFactory.getLogger(Par14Thresholds.class);
  /** Para leer un valor que llega como texto JSON. */
  private static final ObjectMapper MAPPER = new ObjectMapper();

  /** Último valor aceptado, o nulo si nunca llegó uno válido. */
  private final AtomicReference<Versioned> state;
  /** De dónde se lee por HTTP, o nulo si solo se usan eventos. */
  private final ParameterSourcePort source;
  /** Reloj de la caché. */
  private final Clock clock;
  /** Hasta cuándo no hace falta volver a leer. */
  private volatile Instant freshUntil = Instant.EPOCH;
  /** Antes de este instante no se reintenta una lectura fallida. */
  private volatile Instant retryAt = Instant.EPOCH;

  /** Sin lectura por HTTP: rigen los umbrales de siempre. */
  public Par14Thresholds() {
    this(null, Clock.systemUTC());
  }

  /** @param sourceParam lectura de Backoffice, o nulo si no hay */
  @Autowired
  public Par14Thresholds(
      @Autowired(required = false) ParameterSourcePort sourceParam) {
    this(sourceParam, Clock.systemUTC());
  }

  /** @param sourceParam lectura de Backoffice, o nulo si no hay
   * @param clockParam reloj de la caché */
  Par14Thresholds(ParameterSourcePort sourceParam, Clock clockParam) {
    state = new AtomicReference<>();
    source = sourceParam;
    clock = clockParam;
  }

  /** @param value objeto con {@code average} y {@code dimension}, o su texto
   * @param version orden del evento: uno menor o igual no reemplaza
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
    boolean applied = fresh.equals(kept);
    if (applied) {
      freshUntil = clock.instant().plus(TTL);
    }
    return applied;
  }

  /** @return los umbrales vigentes, o los de siempre si no hay */
  public Thresholds current() {
    refreshIfStale();
    Versioned published = state.get();
    return published == null ? Thresholds.DEFAULT : published.limits();
  }

  /** Como {@link #current}, y avisa en el log si PAR-14 no está disponible.
   * @return los umbrales con los que decidir una corrida */
  public Thresholds forRun() {
    Thresholds limits = current();
    if (state.get() == null) {
      LOG.warn("PAR-14 no disponible: se usan los umbrales de siempre");
    }
    return limits;
  }

  private synchronized void refreshIfStale() {
    Instant now = clock.instant();
    if (source == null || now.isBefore(freshUntil) || now.isBefore(retryAt)) {
      return;
    }
    Versioned before = state.get();
    try {
      Thresholds read = source.read(KEY).map(Par14Thresholds::parse)
          .orElse(null);
      if (read == null) {
        LOG.warn("PAR-14 ausente o inválido en Backoffice");
        retryAt = now.plus(RETRY);
        return;
      }
      // Una lectura HTTP es la verdad vigente; conserva el orden de eventos.
      // Si durante el GET llegó un evento, ese es más nuevo y se conserva.
      state.compareAndSet(before,
          new Versioned(read, before == null ? 0L : before.version()));
      freshUntil = now.plus(TTL);
    } catch (RuntimeException unavailable) {
      LOG.warn("No se pudo leer PAR-14 de Backoffice [{}]",
          unavailable.getClass().getSimpleName());
      retryAt = now.plus(RETRY);
    }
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
   * @param version orden del último evento que los trajo */
  private record Versioned(Thresholds limits, long version) { }
}
