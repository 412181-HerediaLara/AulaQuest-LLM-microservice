package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.SkillIncidentCloneRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.SkillIncidentCloneRepository.AuditContext;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.SkillIncidentCloneRepository.CloneLink;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** IT del linaje y la auditoría de clones de {@link SkillIncidentCloneRepository}. */
class SkillIncidentCloneRepositoryIT extends AbstractIntegrationIT {

  private static final String HASH = "a".repeat(64);

  @Autowired SkillIncidentCloneRepository clones;
  @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

  @Test
  void traversesTransitiveLineageWithoutDuplicatesNorCyclesExcludingOrigin() {
    UUID course = UUID.randomUUID();
    UUID origin = newVersion(null);
    UUID clone1 = newVersion(origin);
    UUID clone2 = newVersion(clone1);
    UUID clone3 = newVersion(clone2);
    UUID clone4 = newVersion(origin);
    jdbc.update("update llm.evaluator_skill_versions set source_skill_version_id=? where skill_version_id=?",
        clone3, origin);
    associate(course, clone1, clone2, clone3, clone4);

    List<CloneLink> descendants = clones.findDescendants(origin);

    assertThat(descendants).extracting(CloneLink::cloneSkillVersionId)
        .containsExactlyInAnyOrder(clone1, clone2, clone3, clone4)
        .doesNotContain(origin);
  }

  /**
   * El linaje cruza cohortes: un clon de la cohorte B desciende de una versión
   * de la cohorte A. La propagación recorre todo el linaje y adjunta a cada clon
   * su propia cohorte, sin acotar por la cohorte del incidente.
   */
  @Test
  void propagatesAcrossCohortsAttachingEachCloneOwnCohort() {
    UUID courseA = UUID.randomUUID();
    UUID courseB = UUID.randomUUID();
    UUID origin = newVersion(null);
    UUID a1 = newVersion(origin);
    UUID a2 = newVersion(a1);
    UUID b1 = newVersion(origin);
    UUID b2 = newVersion(b1);
    associate(courseA, a1, a2);
    associate(courseB, b1, b2);

    assertThat(clones.findDescendants(origin))
        .extracting(CloneLink::cloneSkillVersionId, CloneLink::courseCohortId)
        .containsExactlyInAnyOrder(
            tuple(a1, courseA), tuple(a2, courseA), tuple(b1, courseB), tuple(b2, courseB))
        .doesNotContain(tuple(b1, courseA));
  }

  /** Un descendiente sin fila en el catálogo de cursos no se puede notificar en
   * ningún ámbito: el {@code JOIN} interno lo descarta del linaje. */
  @Test
  void dropsClonesWithoutCatalogAssociationFromTheLineage() {
    UUID course = UUID.randomUUID();
    UUID origin = newVersion(null);
    UUID associated = newVersion(origin);
    UUID orphan = newVersion(associated);
    associate(course, associated);

    assertThat(clones.findDescendants(origin))
        .extracting(CloneLink::cloneSkillVersionId)
        .containsExactly(associated)
        .doesNotContain(orphan);
  }

  @Test
  void markForReviewPersistsTheCloneCohortAndReplayIsIdempotent() {
    UUID courseB = UUID.randomUUID();
    UUID origin = newVersion(null);
    UUID clone = newVersion(origin);
    UUID incident = UUID.randomUUID();

    boolean first =
        clones.markForReview(incident, origin, clone, courseB, new AuditContext("req-1", "trace-1"));
    boolean replay =
        clones.markForReview(incident, origin, clone, courseB, new AuditContext("req-1", "trace-1"));

    assertThat(first).isTrue();
    assertThat(replay).isFalse();
    assertThat(auditsFor(incident)).isEqualTo(1);
    assertThat(stateOf(clone)).isEqualTo("AVAILABLE");
    assertThat(jdbc.queryForObject(
        "select course_cohort_id from llm.evaluator_skill_clone_audits where origin_incident_id=?",
        UUID.class, incident)).isEqualTo(courseB);
  }

  @Test
  void marksEachDistinctIncidentOnceAndKeepsTheCloneStateIntact() {
    UUID course = UUID.randomUUID();
    UUID origin = newVersion(null);
    UUID clone = newVersion(origin);
    UUID incident = UUID.randomUUID();

    boolean first =
        clones.markForReview(incident, origin, clone, course, new AuditContext("req-1", "trace-1"));
    boolean replay =
        clones.markForReview(incident, origin, clone, course, new AuditContext("req-1", "trace-1"));

    assertThat(first).isTrue();
    assertThat(replay).isFalse();
    assertThat(auditsFor(incident)).isEqualTo(1);
    assertThat(stateOf(clone)).isEqualTo("AVAILABLE");
    assertThat(jdbc.queryForObject(
        "select status from llm.evaluator_skill_clone_audits where origin_incident_id=?",
        String.class, incident)).isEqualTo("REVIEW_REQUIRED");
  }

  @Test
  void aDifferentIncidentCreatesANewAuditRowForTheSameClone() {
    UUID course = UUID.randomUUID();
    UUID origin = newVersion(null);
    UUID clone = newVersion(origin);
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();

    assertThat(clones.markForReview(first, origin, clone, course, new AuditContext("req", "trace")))
        .isTrue();
    assertThat(clones.markForReview(second, origin, clone, course, new AuditContext("req", "trace")))
        .isTrue();

    assertThat(auditsFor(first)).isEqualTo(1);
    assertThat(auditsFor(second)).isEqualTo(1);
  }

  /** Cadena transitiva de tres niveles con una cohorte por nivel: sin duplicados
   * y con la cohorte correcta adjunta a cada clon. */
  @Test
  void transitiveLineageKeepsDistinctCohortsPerLevelWithoutDuplicates() {
    UUID cohort1 = UUID.randomUUID();
    UUID cohort2 = UUID.randomUUID();
    UUID cohort3 = UUID.randomUUID();
    UUID origin = newVersion(null);
    UUID c1 = newVersion(origin);
    UUID c2 = newVersion(c1);
    UUID c3 = newVersion(c2);
    associate(cohort1, c1);
    associate(cohort2, c2);
    associate(cohort3, c3);

    assertThat(clones.findDescendants(origin))
        .extracting(CloneLink::cloneSkillVersionId, CloneLink::courseCohortId)
        .containsExactlyInAnyOrder(
            tuple(c1, cohort1), tuple(c2, cohort2), tuple(c3, cohort3));
  }

  /**
   * Limpia las skills de prueba {@code it-clone-*} y su linaje para no contaminar el catálogo
   * compartido por el contenedor PostgreSQL de los IT. Sin esto, cada {@code newVersion} deja una
   * skill PÚBLICA viva y {@link EvaluatorSkillsIT} (que valida el catálogo sembrado por V42) ve
   * filas ajenas. Se respeta el orden de las FK {@code ON DELETE RESTRICT}.
   */
  @AfterEach
  void cleanUpCloneFixtures() {
    jdbc.update("""
        delete from llm.evaluator_skill_catalog_courses c
         using llm.evaluator_skill_versions v, llm.evaluator_skill_artifacts ar
         where c.skill_version_id = v.skill_version_id
           and v.artifact_id = ar.artifact_id
           and ar.skill_key like 'it-clone-%'
        """);
    jdbc.update("""
        delete from llm.evaluator_skill_clone_audits a
         using llm.evaluator_skill_versions v, llm.evaluator_skill_artifacts ar
         where (a.origin_skill_version_id = v.skill_version_id
                or a.clone_skill_version_id = v.skill_version_id)
           and v.artifact_id = ar.artifact_id
           and ar.skill_key like 'it-clone-%'
        """);
    jdbc.update("""
        update llm.evaluator_skill_versions v
           set source_skill_version_id = null
          from llm.evaluator_skill_artifacts ar
         where v.artifact_id = ar.artifact_id
           and ar.skill_key like 'it-clone-%'
        """);
    jdbc.update("""
        delete from llm.evaluator_skill_versions v
         using llm.evaluator_skill_artifacts ar
         where v.artifact_id = ar.artifact_id
           and ar.skill_key like 'it-clone-%'
        """);
    jdbc.update("delete from llm.evaluator_skill_artifacts where skill_key like 'it-clone-%'");
    jdbc.update("delete from llm.evaluator_skills where skill_key like 'it-clone-%'");
  }

  private int auditsFor(UUID incident) {
    Integer count = jdbc.queryForObject(
        "select count(*) from llm.evaluator_skill_clone_audits where origin_incident_id=?",
        Integer.class, incident);
    return count == null ? 0 : count;
  }

  private String stateOf(UUID skillVersionId) {
    return jdbc.queryForObject(
        "select state from llm.evaluator_skill_versions where skill_version_id=?",
        String.class, skillVersionId);
  }

  private void associate(UUID course, UUID... versions) {
    for (UUID version : versions) {
      jdbc.update("insert into llm.evaluator_skill_catalog_courses"
          + " (skill_version_id, course_id, created_by_user_id) values (?,?,?)",
          version, course, UUID.randomUUID());
    }
  }

  private UUID newVersion(UUID source) {
    String skillKey = "it-clone-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    jdbc.update("insert into llm.evaluator_skills"
        + " (skill_key,name,description,tool_type,system_instruction,enabled_by_default)"
        + " values (?,?,?,?,?,false)", skillKey, "IT clone", "IT clone", "STATIC_ANALYSIS", "# it");
    UUID artifact = UUID.randomUUID();
    jdbc.update("insert into llm.evaluator_skill_artifacts"
        + " (artifact_id,skill_key,artifact_type) values (?,?,'MARKDOWN')", artifact, skillKey);
    UUID version = UUID.randomUUID();
    jdbc.update("insert into llm.evaluator_skill_versions"
        + " (skill_version_id,artifact_id,version_number,content_markdown,content_hash,state,"
        + " created_by_user_id,source_skill_version_id)"
        + " values (?,?,1,?,?,'AVAILABLE',?,?)",
        version, artifact, "# it " + skillKey, HASH, UUID.randomUUID(), source);
    return version;
  }
}
