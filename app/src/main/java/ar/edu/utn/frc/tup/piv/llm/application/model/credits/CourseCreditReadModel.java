package ar.edu.utn.frc.tup.piv.llm.application.model.credits;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** @param course cohorte
 * @param asOf snapshot
 * @param financial importes canónicos
 * @param physical actividad física independiente */
public record CourseCreditReadModel(UUID course, Instant asOf, FinancialTotals financial, PhysicalReport physical) {
  /** @param summary resumen agregado
   * @param withoutCohort actividad sin cohorte */
  public record Platform(CourseCreditReadModel summary, PhysicalStats withoutCohort) { }

  /** @param finance dato de consulta
   * @param debt dato de consulta
   * @param shortfall dato de consulta
   * @param accounts dato de consulta */
  public record FinancialTotals(CreditReadModel.Finance finance,
      BigDecimal debt,
      BigDecimal shortfall,
      long accounts) { }

  /** @param usage dato de consulta
   * @param cost dato de consulta
   * @param knownCost dato de consulta
   * @param reportedAttempts dato de consulta
   * @param estimatedCosts dato de consulta
   * @param unknownCosts dato de consulta */
  public record PhysicalStats(CreditReadModel.Usage usage,
      BigDecimal cost,
      BigDecimal knownCost,
      long reportedAttempts,
      long estimatedCosts,
      long unknownCosts) { }

  /** @param key dato de consulta
   * @param totals dato de consulta */
  public record Group(String key,
      PhysicalStats totals) { }

  /** @param totals dato de consulta
   * @param domains dato de consulta
   * @param timeseries dato de consulta */
  public record PhysicalReport(PhysicalStats totals,
      List<Group> domains,
      List<Group> timeseries) { }

  /** @param finance dato de consulta
   * @param physical dato de consulta */
  public record Student(CreditReadModel.Summary finance,
      PhysicalReport physical) { }

  /** @param asOf dato de consulta
   * @param items dato de consulta
   * @param nextCursor dato de consulta
   * @param unconfirmedCandidates candidatos no confirmados por Courses */
  public record Students(Instant asOf,
      List<Student> items,
      String nextCursor,
      int unconfirmedCandidates) { }

  /** @param id identificador del alumno
   * @param active matrícula validada por Cursos
   * @param named si tiene etiqueta para mostrar
   * @param rank posición por nombre en el padrón filtrado */
  public record RosterMember(UUID id, boolean active, boolean named, int rank) { }

  /** @param id identificador que se muestra en el padrón
   * @param record datos existentes de un alumno activo, o null */
  public record RosterEntry(UUID id, Student record) { }

  /** @param items filas de la página
   * @param total total de alumnos para la consulta */
  public record RosterPage(List<RosterEntry> items, long total) { }

  /** @param student dato de consulta
   * @param domain dato de consulta
   * @param movement dato de consulta */
  public record Movement(UUID student,
      String domain,
      CreditReadModel.Movement movement) { }

  /** @param asOf dato de consulta
   * @param items dato de consulta
   * @param nextCursor dato de consulta */
  public record History(Instant asOf,
      List<Movement> items,
      String nextCursor) { }
}
