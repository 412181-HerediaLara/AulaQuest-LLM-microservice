package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeCalibrationAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.CalibrationMigrationPreview;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationPreviewPort;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia de la asignación de desafíos a una calibración activa. */
@Repository
public class ChallengeCalibrationAssignmentRepository implements
    CalibrationActivationPreviewPort, ChallengeCalibrationAssignmentPort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate j;

  /** @param jParam plantilla JDBC del datasource propio del servicio. */
  public ChallengeCalibrationAssignmentRepository(JdbcTemplate jParam) {
    this.j = jParam;
  }

  /** Asigna a un desafío la calibración actualmente activa y aprobada.
   * @param challenge desafío a asignar.
   * @param course curso propietario del desafío.
   * @return {@code true} si se creó la asignación (el curso tenía */
  @Override
  public boolean assignActive(UUID challenge, UUID course) {
    return j.update(
            "insert into"
                + " llm.challenge_calibration_assignments(challenge_id,course_id,calibration_run_id)"
                + " select ?,?,a.calibration_run_id from llm.active_calibrations a join"
                + " llm.calibration_runs r on r.id=a.calibration_run_id where a.course_id=? and"
                + " r.state='PASSED'",
            challenge,
            course,
            course)
        == 1;
  }

  /** Verifica si un desafío tiene una asignación de calibración registrada
   * curso.
   * @param challenge desafío a verificar.
   * @param course curso propietario del desafío.
   * @return {@code true} si existe una asignación. */
  public boolean belongsToCourse(UUID challenge, UUID course) {
    Integer count =
        j.queryForObject(
            "select count(*) from llm.challenge_calibration_assignments where challenge_id = ? and"
                + " course_id = ?",
            Integer.class,
            challenge,
            course);
    return count != null && count > 0;
  }

  /** Calcula qué desafíos del curso son migrables (sin bloquear) a una nueva
   * calibración y cuáles están bloqueados (ya tuvieron un primer intento
   * calificado).
   * @param course curso a consultar.
   * @param next calibración candidata a la que se migraría.
   * @return los desafíos migrables y bloqueados del curso. */
  @Override
  public CalibrationMigrationPreview preview(UUID course, UUID next) {
    var rows =
        j.query(
            "select challenge_id,calibration_run_id,locked_at from"
                + " llm.challenge_calibration_assignments where course_id=?",
            (r, n) ->
                new Row(
                    r.getObject("challenge_id", UUID.class),
                    r.getObject("calibration_run_id", UUID.class),
                    r.getObject("locked_at", java.time.OffsetDateTime.class)),
            course);
    var migrable = new java.util.ArrayList<UUID>();
    var locked = new java.util.ArrayList<UUID>();
    for (var x : rows) {
      if (x.lockedAt() == null) {
        migrable.add(x.id());
      } else {
        locked.add(x.id());
      }
    }
    return new CalibrationMigrationPreview(List.copyOf(migrable), List.copyOf(locked));
  }

  /** Migra los desafíos indicados del curso a una nueva calibración, siempre
   * no estén ya bloqueados.
   * @param course curso propietario de los desafíos.
   * @param run calibración destino.
   * @param challenges desafíos a migrar.
   * @return cantidad de desafíos efectivamente migrados. */
  @Override
  public int migrate(UUID course, UUID run, Set<UUID> challenges) {
    if (challenges.isEmpty()) {
      return 0;
    }
    // Un desafío con calibración propia activa no la pierde al recalibrar el
    // curso.
    return j.update(
        "update llm.challenge_calibration_assignments set calibration_run_id=?,assigned_at=now()"
            + " where course_id=? and locked_at is null and challenge_id = any(?)"
            + " and not exists (select 1 from llm.challenge_subcalibration_runs s"
            + " where s.challenge_id = llm.challenge_calibration_assignments.challenge_id and s.active_slot)",
        run,
        course,
        // El driver convierte UUID[] a uuid[]; pedir una conexión aparte para
        // armar el array la dejaba tomada para siempre y agotaba el pool.
        challenges.toArray(UUID[]::new));
  }

  /** Congela la calibración del primer intento calificado (D-11).
   * @param course curso del desafío
   * @param challenge desafío
   * @param attempt primer intento calificado
   * @param run corrida que rigió la evaluación
   * @return true si esta llamada congeló */
  public boolean freezeOnFirstGradedAttempt(UUID course, UUID challenge, UUID attempt, UUID run) {
    return j.update(
            "insert into llm.challenge_calibration_assignments(challenge_id, course_id,"
                + " calibration_run_id, first_attempt_id, locked_at) values (?, ?, ?, ?, now())"
                + " on conflict (challenge_id) do update set"
                + " calibration_run_id = excluded.calibration_run_id,"
                + " first_attempt_id = excluded.first_attempt_id, locked_at = excluded.locked_at,"
                + " assigned_at = now(),"
                + " revision = llm.challenge_calibration_assignments.revision + 1"
                + " where llm.challenge_calibration_assignments.first_attempt_id is null"
                + " and llm.challenge_calibration_assignments.course_id = excluded.course_id",
            challenge,
            course,
            run,
            attempt)
        == 1;
  }

  private record Row(UUID id, UUID run, java.time.OffsetDateTime lockedAt) { }
}
