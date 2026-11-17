package ar.edu.utn.frc.tup.piv.llm.domain.policy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

// Registro del historial de la política, solo de inserción. Usa `//` y no
// Javadoc por lo mismo que FunctionAvailabilityPolicy. Componentes:
//  - previousMode y newMode: null en AGENT antes de V276; en CANCELLED,
//    newMode es el cambio cancelado.
//  - actor: null si lo aplicó el sistema sin una persona.
//  - at: null al agregar; entonces lo fija la base.
public record FunctionPolicyHistoryEntry(
    UUID organizationId,
    ModelFunction function,
    PolicyHistoryAction action,
    FunctionMode previousMode,
    FunctionMode newMode,
    boolean fallbackToOrganization,
    BigDecimal fallbackCapUsd,
    FallbackCapPeriod fallbackCapPeriod,
    int aiHoldHours,
    Instant effectiveAt,
    UUID actor,
    String reason,
    Instant at,
    UUID courseCohortId) {

  /** Largo máximo del motivo, el de la columna. */
  public static final int MAX_REASON_LENGTH = 500;

  /** Valida lo mínimo para que el registro sea auditable. */
  public FunctionPolicyHistoryEntry {
    Objects.requireNonNull(organizationId, "organizationId");
    Objects.requireNonNull(function, "function");
    Objects.requireNonNull(action, "action");
    if (function.name().startsWith("SOCIAL_MODERATION")) {
      throw new IllegalArgumentException(
          "La moderación social no tiene política: " + function);
    }
    if (reason == null || reason.isBlank() || reason.length() > MAX_REASON_LENGTH) {
      throw new IllegalArgumentException(
          "El motivo es obligatorio y de hasta " + MAX_REASON_LENGTH);
    }
  }
}
