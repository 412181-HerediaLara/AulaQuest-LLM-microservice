package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * Verifies that the backfill statements in the migration assign the organization
 * from course_organizations to rows keyed by course cohorts that currently have
 * organization_id NULL, leaving rows for unowned courses as NULL.
 */
class RagOrganizationBackfillIT extends AbstractIntegrationIT {

  private final UUID ownedCourse = UUID.randomUUID();
  private final UUID unownedCourse = UUID.randomUUID();
  private final UUID organization = UUID.randomUUID();
  private final UUID ownedJobId = UUID.randomUUID();
  private final UUID unownedJobId = UUID.randomUUID();
  private final String ownedContentId = "content-owned-" + UUID.randomUUID();
  private final String unownedContentId = "content-unowned-" + UUID.randomUUID();

  private static final String[] TABLES = {"rag_ingestion_jobs", "rag_material_sections"};

  /** Recreates the pre-V221 state this migration test describes: rows that carry no organization. */
  @org.junit.jupiter.api.BeforeEach
  void allowRowsWithoutOrganization() {
    for (String table : TABLES) {
      jdbc.execute("alter table llm." + table + " drop constraint " + table + "_organization_required");
      jdbc.execute("alter table llm." + table + " disable trigger a_it_register_course");
    }
  }

  @AfterEach
  void cleanup() {
    jdbc.update("DELETE FROM llm.rag_ingestion_jobs WHERE id IN (?, ?)", ownedJobId, unownedJobId);
    jdbc.update("DELETE FROM llm.rag_material_sections WHERE course_cohort_id IN (?, ?)",
        ownedCourse, unownedCourse);
    jdbc.update("DELETE FROM llm.course_organizations WHERE course_id = ?", ownedCourse);
    for (String table : TABLES) {
      jdbc.execute("alter table llm." + table + " add constraint " + table
          + "_organization_required check (organization_id is not null) not valid");
      jdbc.execute("alter table llm." + table + " enable trigger a_it_register_course");
    }
  }

  @Test
  void backfillMigrationAssignsOrganizationToOwnedCourseAndLeavesUnownedCourseAsNull() throws IOException {
    jdbc.update(
        "INSERT INTO llm.rag_ingestion_jobs (id, course_cohort_id, content_id, source_type, url, state, organization_id) "
            + "VALUES (?, ?, ?, 'FILE', 'https://example.com/owned.pdf', 'QUEUED', NULL)",
        ownedJobId, ownedCourse, ownedContentId);
    jdbc.update(
        "INSERT INTO llm.rag_ingestion_jobs (id, course_cohort_id, content_id, source_type, url, state, organization_id) "
            + "VALUES (?, ?, ?, 'FILE', 'https://example.com/unowned.pdf', 'QUEUED', NULL)",
        unownedJobId, unownedCourse, unownedContentId);

    jdbc.update(
        "INSERT INTO llm.rag_material_sections (course_cohort_id, content_id, organization_id) VALUES (?, ?, NULL)",
        ownedCourse, ownedContentId);
    jdbc.update(
        "INSERT INTO llm.rag_material_sections (course_cohort_id, content_id, organization_id) VALUES (?, ?, NULL)",
        unownedCourse, unownedContentId);

    jdbc.update("UPDATE llm.rag_ingestion_jobs SET organization_id = NULL WHERE id IN (?, ?)",
        ownedJobId, unownedJobId);
    jdbc.update("UPDATE llm.rag_material_sections SET organization_id = NULL WHERE course_cohort_id IN (?, ?)",
        ownedCourse, unownedCourse);

    assertThat(findJobOrg(ownedJobId)).isNull();
    assertThat(findJobOrg(unownedJobId)).isNull();
    assertThat(findSectionOrg(ownedCourse, ownedContentId)).isNull();
    assertThat(findSectionOrg(unownedCourse, unownedContentId)).isNull();

    jdbc.update(
        "INSERT INTO llm.course_organizations (course_id, organization_id) VALUES (?, ?)",
        ownedCourse, organization);

    PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
    Resource[] resources = resolver.getResources("classpath:db/migration/*backfill_rag_rows_organization.sql");
    assertThat(resources).hasSize(1);
    String migrationSql = resources[0].getContentAsString(StandardCharsets.UTF_8);

    for (String statement : migrationSql.split(";")) {
      String trimmed = statement.trim();
      if (!trimmed.isEmpty()) {
        jdbc.execute(trimmed);
      }
    }

    assertThat(findJobOrg(ownedJobId)).isEqualTo(organization);
    assertThat(findJobOrg(unownedJobId)).isNull();
    assertThat(findSectionOrg(ownedCourse, ownedContentId)).isEqualTo(organization);
    assertThat(findSectionOrg(unownedCourse, unownedContentId)).isNull();
  }

  private UUID findJobOrg(UUID jobId) {
    return jdbc.queryForObject(
        "SELECT organization_id FROM llm.rag_ingestion_jobs WHERE id = ?",
        UUID.class, jobId);
  }

  private UUID findSectionOrg(UUID courseId, String contentId) {
    return jdbc.queryForObject(
        "SELECT organization_id FROM llm.rag_material_sections WHERE course_cohort_id = ? AND content_id = ?",
        UUID.class, courseId, contentId);
  }
}
