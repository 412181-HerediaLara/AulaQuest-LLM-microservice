package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOrganizationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ParameterSourcePort;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Thresholds;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Resolves PAR-14 thresholds for a course organization or explicit platform run.
 * Missing configuration and Backoffice failures are surfaced as 503. */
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

  /** Estado por organización; nunca se comparte entre organizaciones. */
  private final Map<UUID, OrganizationState> tenants = new ConcurrentHashMap<>();
  /**
   * Organización de la corrida institucional, que el worker fija; nulo si no
   *     hay contexto.
   */
  private final OrganizationScopeContext organizations;
  /** De dónde se lee por HTTP, o nulo si solo se usan eventos. */
  private final ParameterSourcePort source;
  /** Dueña persistida de cada curso, o nulo si no se puede resolver. */
  private final CourseOrganizationQueryPort owners;
  /** Reloj de la caché. */
  private final Clock clock;

  /** Sin lectura por HTTP: PAR-14 solo queda disponible al recibir un evento. */
  public Par14Thresholds() {
    this(null, null, null, Clock.systemUTC());
  }

  /** @param sourceParam lectura de Backoffice, o nulo si no hay
   * @param ownersParam dueña persistida de cada curso, o nulo si no hay */
  public Par14Thresholds(ParameterSourcePort sourceParam, CourseOrganizationQueryPort ownersParam) {
    this(sourceParam, ownersParam, null, Clock.systemUTC());
  }

  /** @param sourceParam lectura de Backoffice, o nulo si no hay
   * @param ownersParam dueña persistida de cada curso, o nulo si no hay
   * @param organizationsParam organización de la llamada, o nulo si no hay */
  @Autowired
  public Par14Thresholds(
      @Autowired(required = false) ParameterSourcePort sourceParam,
      @Autowired(required = false) CourseOrganizationQueryPort ownersParam,
      @Autowired(required = false) OrganizationScopeContext organizationsParam) {
    this(sourceParam, ownersParam, organizationsParam, Clock.systemUTC());
  }

  /** @param sourceParam lectura de Backoffice, o nulo si no hay
   * @param ownersParam dueña persistida de cada curso, o nulo si no hay
   * @param clockParam reloj de la caché */
  Par14Thresholds(ParameterSourcePort sourceParam, CourseOrganizationQueryPort ownersParam,
      Clock clockParam) {
    this(sourceParam, ownersParam, null, clockParam);
  }

  /** @param sourceParam lectura de Backoffice, o nulo si no hay
   * @param ownersParam dueña persistida de cada curso, o nulo si no hay
   * @param organizationsParam organización de la llamada, o nulo si no hay
   * @param clockParam reloj de la caché */
  Par14Thresholds(ParameterSourcePort sourceParam, CourseOrganizationQueryPort ownersParam,
      OrganizationScopeContext organizationsParam, Clock clockParam) {
    source = sourceParam;
    owners = ownersParam;
    organizations = organizationsParam;
    clock = clockParam;
  }

  /** @param organizationId organización del evento, o nulo para plataforma
   * @param value objeto con {@code average} y {@code dimension}, o su texto
   * @param version orden del evento: uno menor o igual no reemplaza
   * @return si el valor quedó guardado (el de plataforma solo hace releer) */
  public boolean update(UUID organizationId, JsonNode value, long version) {
    Thresholds parsed = parse(value);
    if (parsed == null) {
      LOG.warn("PAR-14 inválido en la versión {}: se ignora", version);
      return false;
    }
    var fresh = new Versioned(parsed, version);
    if (organizationId == null) {
      // Se relee de Backoffice, que trae siempre el último valor.
      tenants.values().forEach(OrganizationState::invalidate);
      if (source == null) {
        LOG.warn("PAR-14 de plataforma {} sin lectura por HTTP: no se aplica", version);
      }
      return source != null;
    }
    OrganizationState state = tenants.computeIfAbsent(organizationId, id -> new OrganizationState());
    var kept = state.value.accumulateAndGet(fresh, Par14Thresholds::newer);
    boolean applied = fresh.equals(kept);
    if (applied) {
      state.freshUntil = clock.instant().plus(TTL);
    }
    return applied;
  }

  /** @param courseId curso cuya corrida se juzga
   * @return los umbrales efectivos de la organización dueña del curso
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     si falta la organización o no hay configuración efectiva */
  public Thresholds current(UUID courseId) {
    return forRun(courseId);
  }

  /** Como {@link #current}.
   * @param courseId curso cuya corrida se juzga
   * @return los umbrales con los que decidir una corrida */
  public Thresholds forRun(UUID courseId) {
    UUID organizationId = ownerOf(courseId).orElseThrow(() -> unavailable(
        "No se pudo resolver la organización dueña para leer PAR-14.",
        new IllegalStateException("course organization is unavailable")));
    return of(organizationId);
  }

  /** Para la corrida institucional, que no tiene curso: el PAR-14 efectivo de la
   * organización que la encoló, fijada por el worker.
   * @return los umbrales de esa organización
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     si falta la organización o la configuración efectiva */
  public Thresholds forInstitutionalRun() {
    UUID organizationId = Optional.ofNullable(organizations).flatMap(OrganizationScopeContext::organizationId)
        .orElseThrow(() -> unavailable(
            "No se pudo resolver la organización de la corrida institucional para leer PAR-14.",
            new IllegalStateException("institutional run organization is unavailable")));
    return of(organizationId);
  }

  /** @param organizationId organización, o nulo si no se resolvió
   * @return los umbrales de esa organización */
  private Thresholds of(UUID organizationId) {
    OrganizationState state = tenants.computeIfAbsent(organizationId, id -> new OrganizationState());
    refreshIfStale(organizationId, state);
    Versioned published = state.value.get();
    if (published == null) {
      throw unavailable("Backoffice no tiene un valor efectivo configurado para PAR-14.",
          new IllegalStateException("effective PAR-14 value is absent"));
    }
    return published.limits();
  }

  private Optional<UUID> ownerOf(UUID courseId) {
    if (courseId == null || owners == null) {
      return Optional.empty();
    }
    return owners.find(courseId);
  }

  private void refreshIfStale(UUID organizationId, OrganizationState state) {
    synchronized (state) {
      Instant now = clock.instant();
      if (source == null || now.isBefore(state.freshUntil)) {
        return;
      }
      if (now.isBefore(state.retryAt)) {
        throw unavailable("No se pudo actualizar la configuración PAR-14 de Backoffice.",
            new IllegalStateException("effective PAR-14 value is stale"));
      }
      Versioned before = state.value.get();
      try {
        Thresholds read = source.read(organizationId, KEY).map(Par14Thresholds::parse)
            .orElse(null);
        if (read == null) {
          LOG.warn("PAR-14 ausente o inválido en Backoffice");
          state.retryAt = now.plus(RETRY);
          throw unavailable("Backoffice no tiene un valor efectivo configurado para PAR-14.",
              new IllegalStateException("effective PAR-14 value is absent or invalid"));
        }
        // Una lectura HTTP es la verdad vigente; conserva el orden de eventos.
        // Si durante el GET llegó un evento, ese es más nuevo y se conserva.
        state.value.compareAndSet(before,
            new Versioned(read, before == null ? 0L : before.version()));
        state.freshUntil = now.plus(TTL);
      } catch (CodedException failure) {
        state.retryAt = now.plus(RETRY);
        throw failure;
      } catch (RuntimeException failure) {
        LOG.warn("No se pudo leer PAR-14 de Backoffice [{}]",
            failure.getClass().getSimpleName());
        state.retryAt = now.plus(RETRY);
        throw unavailable("No se pudo leer la configuración PAR-14 de Backoffice.", failure);
      }
    }
  }

  private static CodedException unavailable(String detail, Throwable cause) {
    return CatalogCodes.unavailable(detail, "backoffice", cause);
  }

  static Versioned newer(Versioned old, Versioned next) {
    return old != null && old.version() >= next.version() ? old : next;
  }

  static Thresholds parse(JsonNode value) {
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

  /** Lectura de una organización: último valor y cuándo volver a pedirlo. */
  private static final class OrganizationState {
    /** Último valor aceptado, o nulo si nunca llegó uno válido. */
    private final AtomicReference<Versioned> value = new AtomicReference<>();
    /** Hasta cuándo no hace falta volver a leer. */
    private volatile Instant freshUntil = Instant.EPOCH;
    /** Antes de este instante no se reintenta una lectura fallida. */
    private volatile Instant retryAt = Instant.EPOCH;

    private void invalidate() {
      freshUntil = Instant.EPOCH;
      retryAt = Instant.EPOCH;
    }
  }

  /** @param limits umbrales aceptados
   * @param version orden del último evento que los trajo */
  record Versioned(Thresholds limits, long version) { }
}
