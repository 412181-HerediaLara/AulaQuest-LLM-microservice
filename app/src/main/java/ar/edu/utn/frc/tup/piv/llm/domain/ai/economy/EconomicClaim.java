package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy;

import java.util.Objects;
import java.util.UUID;

/** Capacidad interna con fencing; jamás se expone como autorización HTTP.
 * @param operationId operación reservada
 * @param token secreto efímero interno del claim
 * @param generation generación monotónica */
public record EconomicClaim(UUID operationId, UUID token, long generation) {
  /** Valida la capacidad completa. */
  public EconomicClaim {
    Objects.requireNonNull(operationId, "operationId");
    Objects.requireNonNull(token, "token");
    if (generation <= 0) {
      throw new IllegalArgumentException("Generación inválida");
    }
  }

  /** Evita divulgar el token mediante logs accidentales.
   * @return descripción sin capacidad */
  @Override
  public String toString() {
    return "EconomicClaim[redacted]";
  }
}
