package ar.edu.utn.frc.tup.piv.llm.domain.policy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

// Política de disponibilidad de una función de IA en una organización (M2,
// ADR-032). Usa `//` y no Javadoc: Checkstyle exige @param por componente y
// PMD CommentSize topa el Javadoc en 6 líneas (ver RagBenchmarkRunResponse).
// Componentes:
//  - organizationId: dueña; null solo en el default sin guardar.
//  - mode: obligatorio en todas las funciones (AGENT tiene el suyo desde V276).
//  - fallbackCapUsd y fallbackCapPeriod: tope opcional, ambos o ninguno.
//  - aiHoldHours: horas que espera un trabajo sin key ni respaldo.
//  - pending: cambio programado, o null.
//  - version: concurrencia optimista; 0 si todavía no se guardó.
public record FunctionAvailabilityPolicy(
    UUID organizationId,
    ModelFunction function,
    FunctionMode mode,
    boolean fallbackToOrganization,
    BigDecimal fallbackCapUsd,
    FallbackCapPeriod fallbackCapPeriod,
    int aiHoldHours,
    PendingModeChange pending,
    int version,
    UUID updatedBy,
    Instant updatedAt) {

  /** Horas de retención por defecto (decisión 8). */
  public static final int DEFAULT_AI_HOLD_HOURS = 72;

  /** Días de aviso por defecto de un cambio programado (decisión 7). */
  public static final int DEFAULT_NOTICE_DAYS = 7;

  /** Valida las invariantes de la decisión 3. */
  public FunctionAvailabilityPolicy {
    Objects.requireNonNull(function, "function");
    if (function.name().startsWith("SOCIAL_MODERATION")) {
      throw new IllegalArgumentException(
          "La moderación social es de toda la plataforma y no tiene política: " + function);
    }
    if (mode == null) {
      throw new IllegalArgumentException("El modo es obligatorio: " + function);
    }
    if (fallbackCapUsd == null && fallbackCapPeriod != null) {
      throw new IllegalArgumentException("El período del tope necesita un tope");
    }
    if (fallbackCapUsd != null) {
      if (!fallbackToOrganization) {
        throw new IllegalArgumentException("El tope de respaldo solo existe con respaldo habilitado");
      }
      if (fallbackCapUsd.signum() <= 0) {
        throw new IllegalArgumentException("El tope de respaldo debe ser mayor que cero");
      }
      if (fallbackCapPeriod == null) {
        throw new IllegalArgumentException("El tope de respaldo necesita su período");
      }
    }
    if (aiHoldHours <= 0) {
      throw new IllegalArgumentException("aiHoldHours debe ser mayor que cero");
    }
    if (version < 0) {
      throw new IllegalArgumentException("version no puede ser negativa");
    }
  }

  /**
   * Lo que rige sin fila: ORGANIZATION con respaldo, salvo GENERATOR, que
   * hoy ya no cae. Es el comportamiento actual.
   *
   * @param function función
   * @return política sin guardar, sin organización
   */
  public static FunctionAvailabilityPolicy defaultFor(ModelFunction function) {
    return defaultFor(null, function);
  }

  /**
   * El default de una organización.
   *
   * @param organizationId organización
   * @param function función
   * @return política sin guardar ({@code version == 0})
   */
  public static FunctionAvailabilityPolicy defaultFor(UUID organizationId, ModelFunction function) {
    return new FunctionAvailabilityPolicy(
        organizationId,
        function,
        FunctionMode.ORGANIZATION,
        function != ModelFunction.GENERATOR,
        null,
        null,
        DEFAULT_AI_HOLD_HOURS,
        null,
        0,
        null,
        null);
  }

  /** Fecha efectiva de un cambio (decisión 7): ORGANIZATION rige ya; los
   * demás, en la fecha pedida o a los 7 días; una pasada rige ya. Pura.
   * @param now instante del pedido
   * @param requestedMode modo pedido
   * @param requestedEffectiveAt fecha pedida, o {@code null}
   * @return desde cuándo rige; {@code now} si es inmediato */
  public static Instant schedule(
      Instant now, FunctionMode requestedMode, Instant requestedEffectiveAt) {
    Objects.requireNonNull(now, "now");
    Objects.requireNonNull(requestedMode, "requestedMode");
    if (requestedMode.takesEffectImmediately()) {
      return now;
    }
    if (requestedEffectiveAt == null) {
      return now.plus(Duration.ofDays(DEFAULT_NOTICE_DAYS));
    }
    return requestedEffectiveAt.isBefore(now) ? now : requestedEffectiveAt;
  }

  /**
   * Modo que rige en {@code now}: el pendiente vencido manda sin esperar
   * al worker que lo aplica.
   *
   * @param now instante de la consulta
   * @return el modo efectivo
   */
  public Optional<FunctionMode> effectiveAt(Instant now) {
    if (pending != null && pending.isDue(now)) {
      return Optional.of(pending.mode());
    }
    return Optional.ofNullable(mode);
  }

  /**
   * Lo que rige en {@code now}: un pendiente vencido aporta su modo y, si lo
   * trae, su respaldo, sin esperar al worker que lo aplica.
   *
   * @param now instante de la consulta
   * @return esta política, o la que deja el pendiente vencido
   */
  public FunctionAvailabilityPolicy inForceAt(Instant now) {
    if (pending == null || !pending.isDue(now)) {
      return this;
    }
    PendingFallback next = pending.fallback();
    return new FunctionAvailabilityPolicy(organizationId, function, pending.mode(),
        next == null ? fallbackToOrganization : next.toOrganization(),
        next == null ? fallbackCapUsd : next.capUsd(),
        next == null ? fallbackCapPeriod : next.capPeriod(),
        aiHoldHours, null, version, updatedBy, updatedAt);
  }
}
