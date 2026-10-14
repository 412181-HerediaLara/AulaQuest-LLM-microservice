package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Persistencia de la propagación de un incidente de skill a sus clones.
 * Recorre el linaje por {@code source_skill_version_id} sin ciclos ni
 * duplicados, sin acotar por cohorte (propagación cross-cohorte), adjuntando
 * a cada clon la cohorte en la que vive según el catálogo, y marca la
 * auditoría de cada clon sin tocar su {@code state}; la deduplicación usa la
 * clave única de V46. */
@Repository
public class SkillIncidentCloneRepository {

  /** JDBC sobre el esquema propio de {@code llm-service}. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam acceso JDBC al esquema propio */
  public SkillIncidentCloneRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Descubre transitivamente los clones de una versión origen en cualquier
   * cohorte del linaje, sin ciclos ni duplicados y excluyendo el origen.
   * La cohorte se adjunta por clon desde el catálogo y los clones sin
   * asociación de curso se descartan con el JOIN interno.
   * @param originSkillVersionId versión origen marcada por el incidente
   * @return clones descendientes con el autor y la cohorte de cada clon */
  public List<CloneLink> findDescendants(UUID originSkillVersionId) {
    return jdbc.query("""
        with recursive lineage(skill_version_id, author_user_id) as (
          select v.skill_version_id, v.created_by_user_id
            from llm.evaluator_skill_versions v
           where v.source_skill_version_id = ?
          union
          select v.skill_version_id, v.created_by_user_id
            from llm.evaluator_skill_versions v
            join lineage l on v.source_skill_version_id = l.skill_version_id
        )
        select distinct on (l.skill_version_id)
               l.skill_version_id, l.author_user_id, lc.course_id
          from lineage l
          join llm.evaluator_skill_catalog_courses lc
            on lc.skill_version_id = l.skill_version_id
         where l.skill_version_id <> ?
         order by l.skill_version_id, lc.course_id
        """,
        (rs, row) -> new CloneLink(
            rs.getObject("skill_version_id", UUID.class),
            rs.getObject("author_user_id", UUID.class),
            rs.getObject("course_id", UUID.class)),
        originSkillVersionId, originSkillVersionId);
  }

  /** @param incidentId incidente que motiva la auditoría
   * @param originSkillVersionId versión origen afectada
   * @param cloneSkillVersionId clon a marcar
   * @param courseCohortId cohorte del clon, no la del incidente
   * @param context correlación de la petición
   * @return {@code true} si se insertó recién */
  @Transactional
  public boolean markForReview(UUID incidentId, UUID originSkillVersionId,
      UUID cloneSkillVersionId, UUID courseCohortId, AuditContext context) {
    return jdbc.update("""
        insert into llm.evaluator_skill_clone_audits
          (origin_skill_version_id, clone_skill_version_id, origin_incident_id,
           course_cohort_id, flagged, status, marked_by_user_id, request_id, traceparent)
        values (?, ?, ?, ?, true, 'REVIEW_REQUIRED', null, ?, ?)
        on conflict (origin_skill_version_id, clone_skill_version_id, origin_incident_id) do nothing
        """,
        originSkillVersionId, cloneSkillVersionId, incidentId, courseCohortId,
        context.requestId(), context.traceparent()) == 1;
  }

  /** Clon descendiente de una versión origen.
   * @param cloneSkillVersionId versión clonada
   * @param authorUserId autor del clon, o {@code null}
   * @param courseCohortId cohorte del clon en el catálogo */
  public record CloneLink(UUID cloneSkillVersionId, UUID authorUserId,
      UUID courseCohortId) { }

  /** Correlación de la petición que dispara la marca.
   * @param requestId identificador de request
   * @param traceparent contexto de traza W3C */
  public record AuditContext(String requestId, String traceparent) { }
}
