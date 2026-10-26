package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import java.util.Objects;
import java.util.UUID;

/** @param course cohorte autorizada
 * @param student alumno
 * @param view vista
 * @param period período opcional
 * @param page paginación
 * @param references filtros administrativos */
public record CreditHistoryQuery(UUID course, UUID student, View view, ConsumptionFilter period, Page page, References references) {
  /** Máximo de página. */
  public static final int MAX_LIMIT = 100;

  /** Valida identidad y paginación sin conceder autoridad. */
  public CreditHistoryQuery {
    Objects.requireNonNull(course);
    Objects.requireNonNull(student);
    Objects.requireNonNull(view);
    Objects.requireNonNull(page);
    Objects.requireNonNull(references);
  }
  /** @return posición exclusiva */
  public String cursor() {
    return page.cursor();
  }
  /** @return tamaño de página */
  public int limit() {
    return page.limit();
  }
  /** @return intento opcional */
  public UUID attempt() {
    return references.attempt();
  }
  /** @return operación opcional */
  public UUID operation() {
    return references.operation();
  }

  /** Vistas; EVENTS es exclusivo de ADMIN. */
  public enum View { MOVEMENTS, RESERVATIONS, EVENTS }

  /** @param cursor posición exclusiva
   * @param limit tamaño acotado */
  public record Page(String cursor, int limit) {
    /** Valida la cota de lectura. */
    public Page {
      if (limit < 1 || limit > MAX_LIMIT) {
        throw new InvalidConsumptionParameterException("limit", "limit debe estar entre 1 y 100");
      }
    }
  }
  /** @param attempt intento opcional
   * @param operation operación opcional */
  public record References(UUID attempt, UUID operation) { }
}
