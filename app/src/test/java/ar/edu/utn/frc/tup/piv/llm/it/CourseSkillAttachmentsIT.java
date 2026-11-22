package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.VersionedSkillRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase.Result;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort.CatalogEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort.CatalogQuery;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort.SkillMetadata;
import ar.edu.utn.frc.tup.piv.llm.application.skill.CourseSkillAttachmentService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillCatalogQueryService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillManagementService;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillArtifact;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Conjunto activo de skills de un curso por versión exacta, y catálogo con las skills propias. */
class CourseSkillAttachmentsIT extends AbstractIntegrationIT {
  private static final String PREFIX = "it-csa-";
  private static final UUID OTHER_TEACHER = UUID.randomUUID();

  @Autowired CourseSkillAttachmentService attachments;
  @Autowired SkillCatalogQueryService catalog;
  @Autowired VersionedSkillRepository repository;

  @AfterEach
  void cleanUp() {
    String versions = "select v.skill_version_id from llm.evaluator_skill_versions v"
        + " join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id"
        + " where a.skill_key like '" + PREFIX + "%'";
    jdbc.update("delete from llm.evaluator_skill_attachments where skill_version_id in (" + versions + ")");
    jdbc.update("delete from llm.evaluator_skill_versions where skill_version_id in (" + versions + ")");
    jdbc.update("delete from llm.evaluator_skill_artifacts where skill_key like '" + PREFIX + "%'");
  }

  private UUID skill(String visibility, UUID author) {
    String key = PREFIX + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    SkillArtifact artifact = repository.saveArtifact(
        new SkillArtifact(UUID.randomUUID(), key, "MARKDOWN", Instant.now()));
    repository.updateMetadata(key, new SkillMetadata("Skill " + key, "d", visibility));
    return repository.saveVersion(new SkillVersion(UUID.randomUUID(), artifact.artifactId(), 1,
        "# " + key, "b".repeat(64), SkillState.AVAILABLE, author, Instant.now(), Instant.now(), null))
        .skillVersionId();
  }

  private UUID course() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    return course;
  }

  private List<UUID> active(UUID course) {
    return attachments.active(course).stream().map(Result::skillVersionId).toList();
  }

  @Test
  void theCatalogWithOwnSkillsListsThePublicOnesAndTheCallersPrivateOnesButNotOthers() {
    UUID publicVersion = skill("PUBLIC", OTHER_TEACHER);
    UUID mine = skill("PRIVATE", TEACHER);
    UUID theirs = skill("PRIVATE", OTHER_TEACHER);
    var query = new CatalogQuery(null, PREFIX, null, null, null, null, "GLOBAL_PUBLIC");

    assertThat(catalog.search(query)).extracting(CatalogEntry::skillVersionId)
        .containsExactly(publicVersion);
    var withOwn = catalog.searchWithOwn(query, TEACHER);

    assertThat(withOwn).extracting(CatalogEntry::skillVersionId)
        .containsExactlyInAnyOrder(publicVersion, mine).doesNotContain(theirs);
    assertThat(withOwn).allSatisfy(entry -> assertThat(entry.version()).isEqualTo(1));
  }

  @Test
  void replacingAddsRemovesReordersAndClearsTheSetOfTheCourse() {
    UUID course = course();
    UUID a = skill("PUBLIC", TEACHER);
    UUID b = skill("PUBLIC", TEACHER);
    UUID c = skill("PRIVATE", TEACHER);
    assertThat(active(course)).isEmpty();

    attachments.replace(course, List.of(a, b));
    assertThat(active(course)).containsExactly(a, b);

    var reordered = attachments.replace(course, List.of(b, c, a, b));
    assertThat(reordered.skills()).extracting(Result::skillVersionId).containsExactly(b, c, a);
    assertThat(reordered.recalibrationRequired()).isFalse();

    attachments.replace(course, List.of(c));
    assertThat(active(course)).containsExactly(c);
    assertThat(jdbc.queryForObject("select count(*) from llm.evaluator_skill_attachments"
        + " where course_id = ? and is_active = false and detached_at is not null",
        Integer.class, course)).isEqualTo(2);

    attachments.replace(course, List.of());
    assertThat(active(course)).isEmpty();

    attachments.replace(course, List.of(a));
    assertThat(active(course)).containsExactly(a);
  }

  @Test
  void aCourseNeverSeesOrChangesTheSkillsOfAnotherCourse() {
    UUID mine = course();
    UUID other = course();
    UUID shared = skill("PUBLIC", TEACHER);
    UUID onlyOther = skill("PUBLIC", TEACHER);
    attachments.replace(other, List.of(shared, onlyOther));

    attachments.replace(mine, List.of(shared));
    attachments.replace(mine, List.of());

    assertThat(active(mine)).isEmpty();
    assertThat(active(other)).containsExactly(shared, onlyOther);
  }

  @Test
  void aVersionThatIsNotAvailableCannotBeAttachedAndNothingChanges() {
    UUID course = course();
    UUID ok = skill("PUBLIC", TEACHER);
    UUID suspended = skill("PUBLIC", TEACHER);
    jdbc.update("update llm.evaluator_skill_versions set state = 'SUSPENDED' where skill_version_id = ?",
        suspended);
    attachments.replace(course, List.of(ok));

    assertThatThrownBy(() -> attachments.replace(course, List.of(ok, suspended)))
        .isInstanceOf(SkillManagementService.SkillSemanticValidationException.class);
    assertThatThrownBy(() -> attachments.replace(course, List.of(UUID.randomUUID())))
        .isInstanceOf(SkillManagementService.SkillNotFoundException.class);

    assertThat(active(course)).containsExactly(ok);
  }

  @Test
  void changingTheSetOfACalibratedCourseAsksForARecalibrationButOnlyWhenItChanged() {
    UUID course = calibratedCourse();
    UUID a = skill("PUBLIC", TEACHER);

    assertThat(attachments.replace(course, List.of(a)).recalibrationRequired()).isTrue();
    assertThat(attachments.replace(course, List.of(a)).recalibrationRequired()).isFalse();
    assertThat(attachments.replace(course, List.of()).recalibrationRequired()).isTrue();
  }

  private UUID calibratedCourse() {
    UUID course = course();
    UUID family = UUID.randomUUID();
    UUID rubric = UUID.randomUUID();
    jdbc.update("insert into llm.rubric_families (id, scope, course_id, name, created_by_user_id, organization_id)"
        + " values (?, 'COURSE', ?, ?, ?, ?)", family, course, "RF-" + family, TEACHER, TestOrganization.ID);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, name, rubric_kind,"
        + " created_by_user_id) values (?, ?, 1, 'Rúbrica', 'MODULAR_CUSTOM', ?)", rubric, family, TEACHER);
    jdbc.update("insert into llm.rubric_custom_dimensions (rubric_version_id, dimension_key, label, criterion,"
        + " weight, anchors) values (?, 'design', 'Diseño', 'criterio', 100, '{}'::jsonb)", rubric);
    jdbc.update("update llm.rubric_version_v2 set state = 'PUBLISHED', published_at = now() where id = ?", rubric);
    UUID goldenFamily = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    jdbc.update("insert into llm.golden_set_families (id, scope, course_id, name, created_by_user_id, organization_id)"
        + " values (?, 'COURSE', ?, ?, ?, ?)", goldenFamily, course, "GF-" + goldenFamily, TEACHER,
        TestOrganization.ID);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id,"
        + " published_at) values (?, ?, 1, 'PUBLISHED', ?, now())", golden, goldenFamily, TEACHER);
    UUID run = UUID.randomUUID();
    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id,"
        + " model_deployment_id, state, reason, created_by_user_id, finished_at)"
        + " values (?, ?, ?, ?, ?, 'PASSED', 'MANUAL', ?, now())",
        run, course, rubric, golden, fakeDeployment("evaluator"), TEACHER);
    jdbc.update("insert into llm.active_calibrations (course_id, calibration_run_id, activated_by_user_id)"
        + " values (?, ?, ?)", course, run, TEACHER);
    return course;
  }
}
