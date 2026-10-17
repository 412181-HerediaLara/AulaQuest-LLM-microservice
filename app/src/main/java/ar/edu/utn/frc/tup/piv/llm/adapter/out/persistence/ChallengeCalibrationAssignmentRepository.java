package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeCalibrationAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.CalibrationMigrationPreview;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationPreviewPort;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia de la asignación de desafíos a una calibración activa. */
@Repository
public class ChallengeCalibrationAssignmentRepository implements
    CalibrationActivationPreviewPort, ChallengeCalibrationAssignmentPort {
  /** Posición del conjunto de desafíos en la sentencia de migración. */
  private static final int CHALLENGES_PARAMETER = 3;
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
    // Un desafío con calibración propia activa no la pierde al recalibrar el curso.
    return j.execute((ConnectionCallback<Integer>) connection -> {
      var array = connection.createArrayOf("uuid", challenges.toArray());
      try (var statement = connection.prepareStatement(
          "update llm.challenge_calibration_assignments set calibration_run_id=?,assigned_at=now()"
            + " where course_id=? and locked_at is null and challenge_id = any(?)"
            + " and not exists (select 1 from llm.challenge_subcalibration_runs s"
            + " where s.challenge_id = llm.challenge_calibration_assignments.challenge_id and s.active_slot)")) {
        statement.setObject(1, run);
        statement.setObject(2, course);
        statement.setArray(CHALLENGES_PARAMETER, array);
        return statement.executeUpdate();
      } finally {
        array.free();
      }
    });
  }

  /** Bloquea la asignación de un desafío en su primer intento calificado,
   * fijando la calibración usada para que no cambie con migraciones
   * posteriores.
   * @param challenge desafío a bloquear.
   * @param attempt primer intento que dispara el bloqueo.
   * @return {@code true} si se bloqueó (todavía no tenía primer intento */
  public boolean lockOnFirstAttempt(UUID challenge, UUID attempt) {
    return j.update(
            "update llm.challenge_calibration_assignments set first_attempt_id=?,locked_at=now()"
                + " where challenge_id=? and first_attempt_id is null",
            attempt,
            challenge)
        == 1;
  }

  private record Row(UUID id, UUID run, java.time.OffsetDateTime lockedAt) { }
}
