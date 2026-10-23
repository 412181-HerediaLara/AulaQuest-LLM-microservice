package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import java.util.Objects;
import java.util.UUID;

/** Consulta acotada a una cuenta; la autorización ocurre antes del puerto.
 * @param course cohorte
 * @param student alumno
 * @param view vista permitida por el controller
 * @param period rango opcional; null significa todo el historial
 * @param cursor cursor contextual
 * @param limit tamaño
 * @param attempt filtro administrativo opcional
 * @param operation filtro administrativo opcional */
public record CreditHistoryQuery(UUID course, UUID student, View view, ConsumptionFilter period,
    String cursor, int limit, UUID attempt, UUID operation) {
  /** Máximo de página. */
  public static final int MAX_LIMIT = 100;

  /** Valida tipos y límites sin inferir autoridad. */
  public CreditHistoryQuery {
    Objects.requireNonNull(course, "course");
    Objects.requireNonNull(student, "student");
    Objects.requireNonNull(view, "view");
    if (limit < 1 || limit > MAX_LIMIT) {
      throw new InvalidConsumptionParameterException("limit", "limit debe estar entre 1 y 100");
    }
  }

  /** Vistas; EVENTS no se publica en STUDENT. */
  public enum View { MOVEMENTS, RESERVATIONS, EVENTS }
}
