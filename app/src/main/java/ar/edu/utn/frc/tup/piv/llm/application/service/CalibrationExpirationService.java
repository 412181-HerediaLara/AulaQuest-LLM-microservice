package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Expira calibraciones activas cuando cambia la rúbrica, el golden set o las
 * skills del curso, o cuando vencen por tiempo. */
@Service
public class CalibrationExpirationService {
  /** Acceso JDBC para las consultas de detección de corridas a expirar. */
  private final JdbcTemplate jdbc;
  /** Repositorio de corridas de calibración, usado para marcar. */
  private final CalibrationRunRepository runs;

  /** @param jdbcParam acceso JDBC para las consultas de detección de corridas
   * @param runsParam repositorio de corridas de calibración */
  public CalibrationExpirationService(JdbcTemplate jdbcParam, CalibrationRunRepository runsParam) {
    this.jdbc = jdbcParam;
    this.runs = runsParam;
  }

  /** Expira las calibraciones activas o de plataforma cuya familia de rúbrica
   * publicó una nueva versión.
   * @param rubricFamilyId id de la familia de rúbrica cuya nueva versión */
  @Transactional
  public void expireByRubric(UUID rubricFamilyId) {
    jdbc.queryForList(
            """
            select r.id from llm.calibration_runs r
            join llm.active_calibrations a on a.calibration_run_id = r.id
            join llm.rubric_version_v2 v on v.id = r.rubric_version_id
            where v.family_id = ? and r.state = 'PASSED'
            union
            select r.id from llm.calibration_runs r
            join llm.rubric_version_v2 v on v.id = r.rubric_version_id
            where v.family_id = ? and r.stage = 'PLATFORM' and r.state = 'PASSED'
            """,
            UUID.class,
            rubricFamilyId,
            rubricFamilyId)
        .forEach(id -> runs.expire(id, "NEW_RUBRIC_VERSION"));
  }

  /** Expira las calibraciones activas o de plataforma cuya familia de golden
   * publicó una nueva versión.
   * @param goldenSetFamilyId id de la familia de golden set cuya nueva */
  @Transactional
  public void expireByGoldenSet(UUID goldenSetFamilyId) {
    jdbc.queryForList(
            """
            select r.id from llm.calibration_runs r
            join llm.active_calibrations a on a.calibration_run_id = r.id
            join llm.golden_set_versions v on v.id = r.golden_set_version_id
            where v.family_id = ? and r.state = 'PASSED'
            union
            select r.id from llm.calibration_runs r
            join llm.golden_set_versions v on v.id = r.golden_set_version_id
            where v.family_id = ? and r.stage = 'PLATFORM' and r.state = 'PASSED'
            """,
            UUID.class,
            goldenSetFamilyId,
            goldenSetFamilyId)
        .forEach(id -> runs.expire(id, "NEW_GOLDEN_SET_VERSION"));
  }

  /** Expira la calibración activa de un curso cuyo conjunto de skills cambió.
   * @param courseId curso cuyas skills activas cambiaron */
  @Transactional
  public void expireBySkills(UUID courseId) {
    jdbc.queryForList(
            """
            select r.id from llm.calibration_runs r
            join llm.active_calibrations a on a.calibration_run_id = r.id
            where a.course_id = ? and r.state = 'PASSED'
            """,
            UUID.class,
            courseId)
        .forEach(id -> runs.expire(id, "SKILLS_CHANGED"));
  }

  /** Expira una corrida concreta cuyo conjunto de skills dejó de ser el del
   * curso. Va en transacción propia: debe quedar guardado aunque quien la pide
   * deshaga su trabajo al rechazar la activación.
   * @param runId corrida a expirar */
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void expireRunBySkills(UUID runId) {
    runs.expire(runId, "SKILLS_CHANGED");
  }

  /** Expira las calibraciones activas o de plataforma cuya antigüedad superó el
   * límite de días configurado (perfil del curso, o el institucional si el
   * curso no tiene uno propio). */
  @Transactional
  public void expireByTimeLimit() {
    jdbc.queryForList(
            """
select r.id from llm.calibration_runs r
join llm.active_calibrations a on a.calibration_run_id = r.id
left join llm.course_calibration_profiles cp on cp.course_id = a.course_id
cross join llm.institutional_calibration_profiles ip
where r.state = 'PASSED' and r.finished_at is not null
  and (
    (cp.expiration_days is not null and extract(day from now() - r.finished_at) >= cp.expiration_days)
    or (cp.expiration_days is null and ip.expiration_days is not null and extract(day from now() - r.finished_at) >= ip.expiration_days)
  )
union
select r.id from llm.calibration_runs r
cross join llm.institutional_calibration_profiles ip
where r.stage = 'PLATFORM' and r.state = 'PASSED' and r.finished_at is not null
  and ip.expiration_days is not null and extract(day from now() - r.finished_at) >= ip.expiration_days
""",
            UUID.class)
        .forEach(id -> runs.expire(id, "TIME_LIMIT_EXCEEDED"));
  }
}
