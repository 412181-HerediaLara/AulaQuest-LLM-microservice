package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.VersionedSkillRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillUsagePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillCloneService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillVisibilityService;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillAttachment;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillCatalogTag;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.UsagePage;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;

/** Exercises V45 repository operations against PostgreSQL rather than an in-memory double. */
@EnabledIfSystemProperty(named = "integration", matches = "true")
class VersionedSkillsIT extends AbstractIntegrationIT {
  @Autowired
  private VersionedSkillRepository repository;

  @Autowired
  private SkillMarkdownSanitizer sanitizer;

  @Test
  void persistsAttachmentsUsageFavoritesAndStateAudit() {
    UUID versionId = jdbc.queryForObject(
        "select v.skill_version_id from llm.evaluator_skill_versions v"
            + " join llm.evaluator_skill_artifacts a on a.artifact_id = v.artifact_id"
            + " where a.skill_key = 'code_quality' and v.version_number = 1",
        UUID.class);
    UUID courseId = UUID.randomUUID();
    UUID userId = UUID.randomUUID();
    SkillAttachment attachment = new SkillAttachment(
        UUID.randomUUID(), courseId, UUID.randomUUID(), versionId, true, 0, Instant.now(), null);

    repository.saveAttachment(attachment);
    repository.recordUsage(new SkillUsagePort.Usage(
        versionId, courseId, attachment.challengeId(), null, null, "ATTACHMENT",
        null, Instant.now(), "request-v45", "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01"));
    repository.addFavorite(userId, versionId, false);

    assertThat(repository.findAttachments(courseId, attachment.challengeId()))
        .extracting(SkillAttachment::skillVersionId)
        .containsExactly(versionId);
    assertThat(repository.findUsage(courseId, attachment.challengeId(), versionId, true,
            new UsagePage(null, null)))
        .extracting(SkillUsagePort.Usage::usageKind)
        .containsExactly("ATTACHMENT");
    assertThat(jdbc.queryForObject(
        "select count(*) from llm.evaluator_skill_version_favorites"
            + " where user_id = ? and skill_version_id = ?", Integer.class, userId, versionId))
        .isEqualTo(1);

    assertThat(repository.transition(new SkillVersionPort.TransitionData(versionId,
        SkillState.UNDER_REVIEW, userId, "security-review", "request-v45",
        "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01")))
        .get().extracting(value -> value.state()).isEqualTo(SkillState.UNDER_REVIEW);
    assertThat(jdbc.queryForObject(
        "select count(*) from llm.evaluator_skill_version_state_history"
            + " where skill_version_id = ? and new_state = 'UNDER_REVIEW'",
        Integer.class, versionId)).isGreaterThanOrEqualTo(1);

    repository.transition(new SkillVersionPort.TransitionData(versionId, SkillState.AVAILABLE, userId,
        "restore", "request-v45", "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01"));
    repository.removeFavorite(userId, versionId);
  }

  @Test
  void tracedFavoriteUsesVisibilityOfItsExactVersion() {
    UUID versionId = jdbc.queryForObject(
        "select v.skill_version_id from llm.evaluator_skill_versions v "
            + "join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id "
            + "where a.skill_key='code_quality' and v.version_number=1", UUID.class);
    UUID userId = UUID.randomUUID();
    String expectedVisibility = jdbc.queryForObject(
        "select s.visibility from llm.evaluator_skill_versions v "
            + "join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id "
            + "join llm.evaluator_skills s on s.skill_key=a.skill_key "
            + "where v.skill_version_id=?", String.class, versionId);
    try {
      repository.addFavorite(userId, versionId, false, "req-favorite", "trace-favorite");

      assertThat(jdbc.queryForObject("select visibility_at_favorite "
          + "from llm.evaluator_skill_version_favorites where user_id=? and skill_version_id=?",
          String.class, userId, versionId)).isEqualTo(expectedVisibility);
    } finally {
      jdbc.update("delete from llm.evaluator_skill_favorite_visibility_history where favorite_id in "
          + "(select favorite_id from llm.evaluator_skill_version_favorites where user_id=?)", userId);
      jdbc.update("delete from llm.evaluator_skill_version_favorites where user_id=?", userId);
    }
  }

  @Test
  void publicToPrivateRetainsUsageAndMarksExternalFavoriteUnavailable() {
    UUID versionId = jdbc.queryForObject(
        "select v.skill_version_id from llm.evaluator_skill_versions v "
            + "join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id "
            + "join llm.evaluator_skills s on s.skill_key=a.skill_key "
            + "where a.skill_key='test_runner' and v.version_number=1", UUID.class);
    UUID userId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    repository.addFavorite(userId, versionId, false);
    repository.recordUsage(new SkillUsagePort.Usage(versionId, courseId, null, null, null,
        "ATTACHMENT", null, Instant.now(), "req-private", "trace-private"));

    try {
      new SkillVisibilityService(repository).change("test_runner", "Test runner", "", "PRIVATE");

      assertThat(jdbc.queryForObject("select availability from llm.evaluator_skill_version_favorites "
          + "where user_id=? and skill_version_id=?", String.class, userId, versionId))
          .isEqualTo("UNAVAILABLE_PRIVATE_EXTERNAL");
      assertThat(jdbc.queryForObject("select count(*) from "
          + "llm.evaluator_skill_favorite_visibility_history h join "
          + "llm.evaluator_skill_version_favorites f on f.favorite_id=h.favorite_id "
          + "where f.user_id=? and f.skill_version_id=? and h.previous_status='AVAILABLE' "
          + "and h.new_status='UNAVAILABLE_PRIVATE_EXTERNAL' and h.reason_code=?", Integer.class,
          userId, versionId, "ORIGIN_TURNED_PRIVATE")).isEqualTo(1);
      assertThat(repository.findUsage(courseId, null, versionId, true,
          new UsagePage(null, null))).hasSize(1);
    } finally {
      repository.updateMetadata("test_runner", new SkillVersionPort.SkillMetadata(
          "Test runner", "", "PUBLIC"));
    }
  }

  @Test
  void cloneIsPrivateIndependentAndDoesNotCopyFavorites() {
    UUID sourceId = jdbc.queryForObject(
        "select v.skill_version_id from llm.evaluator_skill_versions v "
            + "join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id "
            + "where a.skill_key='architecture_linter' and v.version_number=1", UUID.class);
    UUID userId = UUID.randomUUID();
    repository.addFavorite(userId, sourceId, false);
    String targetKey = "it_clone_" + UUID.randomUUID().toString().replace("-", "");
    var clone = new SkillCloneService(repository, repository, sanitizer).clone(sourceId, targetKey, userId,
        "req-clone", "trace-clone");
    try {
      assertThat(clone.sourceSkillVersionId()).isEqualTo(sourceId);
      assertThat(repository.findVersionWithMetadata(clone.skillVersionId()).orElseThrow().visibility())
          .isEqualTo("PRIVATE");
      assertThat(jdbc.queryForObject("select count(*) from llm.evaluator_skill_version_favorites "
          + "where user_id=? and skill_version_id=?", Integer.class, userId,
          clone.skillVersionId())).isZero();
      assertThat(jdbc.queryForObject("select count(*) from llm.evaluator_skill_clone_audits "
          + "where origin_skill_version_id=? and clone_skill_version_id=?", Integer.class,
          sourceId, clone.skillVersionId())).isEqualTo(1);
    } finally {
      jdbc.update("delete from llm.evaluator_skill_clone_audits where clone_skill_version_id=?",
          clone.skillVersionId());
      jdbc.update("delete from llm.evaluator_skill_versions where skill_version_id=?",
          clone.skillVersionId());
      jdbc.update("delete from llm.evaluator_skill_artifacts where artifact_id=?",
          clone.artifactId());
      jdbc.update("delete from llm.evaluator_skills where skill_key=?", targetKey);
    }
  }

  @Test
  void globalCatalogNeverRevealsPrivateVersion() {
    UUID versionId = jdbc.queryForObject(
        "select v.skill_version_id from llm.evaluator_skill_versions v "
            + "join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id "
            + "where a.skill_key='code_quality' and v.version_number=1", UUID.class);
    try {
      repository.updateMetadata("code_quality", new SkillVersionPort.SkillMetadata(
          "Code quality", "", "PRIVATE"));

      assertThat(repository.search(new SkillCatalogPort.CatalogQuery(null, null, null, null, null,
          null, "GLOBAL_PUBLIC")).stream()
          .map(SkillCatalogPort.CatalogEntry::skillVersionId)).doesNotContain(versionId);
    } finally {
      repository.updateMetadata("code_quality", new SkillVersionPort.SkillMetadata(
          "Code quality", "", "PUBLIC"));
    }
  }

  @Test
  void globalCatalogDoesNotDuplicateVersionsAssociatedToSeveralCourses() {
    UUID versionId = jdbc.queryForObject(
        "select v.skill_version_id from llm.evaluator_skill_versions v "
            + "join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id "
            + "where a.skill_key='code_quality' and v.version_number=1", UUID.class);
    UUID firstCourse = UUID.randomUUID();
    UUID secondCourse = UUID.randomUUID();
    repository.associate(versionId, firstCourse, 0, UUID.randomUUID());
    repository.associate(versionId, secondCourse, 0, UUID.randomUUID());
    try {
      assertThat(repository.search(new SkillCatalogPort.CatalogQuery(null, null, null, null, null,
          null, "GLOBAL_PUBLIC")).stream()
          .filter(entry -> entry.skillVersionId().equals(versionId))).hasSize(1);
    } finally {
      jdbc.update("delete from llm.evaluator_skill_catalog_courses where skill_version_id=? "
          + "and course_id in (?,?)", versionId, firstCourse, secondCourse);
    }
  }

  @Test
  void promotingAnExistingCustomTagUpdatesItsType() {
    String tagName = "it-promote-" + UUID.randomUUID().toString().replace("-", "");
    UUID actor = UUID.randomUUID();
    repository.upsertTag(new SkillCatalogTag(null, tagName, "Custom",
        SkillCatalogTag.TagType.CUSTOM), actor);

    SkillCatalogTag promoted = repository.upsertTag(new SkillCatalogTag(null, tagName,
        "Central", SkillCatalogTag.TagType.CENTRAL), actor);

    assertThat(promoted.type()).isEqualTo(SkillCatalogTag.TagType.CENTRAL);
    jdbc.update("delete from llm.evaluator_skill_catalog_tags where normalized_name=?", tagName);
  }

  @Test
  void tagsAreScopedToPublicGlobalAndAssociatedCourse() {
    UUID versionId = jdbc.queryForObject(
        "select v.skill_version_id from llm.evaluator_skill_versions v "
            + "join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id "
            + "where a.skill_key='code_quality' and v.version_number=1", UUID.class);
    UUID courseId = UUID.randomUUID();
    String tagName = "it-scope-" + UUID.randomUUID().toString().replace("-", "");
    SkillCatalogTag tag = repository.upsertTag(new SkillCatalogTag(null, tagName, "Scoped",
        SkillCatalogTag.TagType.CUSTOM), UUID.randomUUID());
    repository.attachTag(versionId, tagName, UUID.randomUUID());
    repository.associate(versionId, courseId, 0, UUID.randomUUID());
    try {
      repository.updateMetadata("code_quality", new SkillVersionPort.SkillMetadata(
          "Code quality", "", "PRIVATE"));
      assertThat(repository.tags("GLOBAL_PUBLIC", null)).extracting(SkillCatalogTag::name)
          .doesNotContain(tagName);
      assertThat(repository.tags("COURSE", courseId)).extracting(SkillCatalogTag::name)
          .contains(tagName);
    } finally {
      repository.updateMetadata("code_quality", new SkillVersionPort.SkillMetadata(
          "Code quality", "", "PUBLIC"));
      jdbc.update("delete from llm.evaluator_skill_version_tags where skill_version_id=? and tag_id=?",
          versionId, tag.id());
      jdbc.update("delete from llm.evaluator_skill_catalog_courses where skill_version_id=? and course_id=?",
          versionId, courseId);
      jdbc.update("delete from llm.evaluator_skill_catalog_tags where tag_id=?", tag.id());
    }
  }

  @Test
  void catalogFiltersByTagPopulatesVisibleTagsAndHidesPrivateMatches() {
    UUID publicVersionId = jdbc.queryForObject(
        "select v.skill_version_id from llm.evaluator_skill_versions v "
            + "join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id "
            + "where a.skill_key='code_quality' and v.version_number=1", UUID.class);
    String tagName = "it-filter-" + UUID.randomUUID().toString().replace("-", "");
    SkillCatalogTag tag = repository.upsertTag(new SkillCatalogTag(null, tagName, "Filter",
        SkillCatalogTag.TagType.CUSTOM), UUID.randomUUID());
    repository.attachTag(publicVersionId, tagName, UUID.randomUUID());
    try {
      var matching = repository.search(new SkillCatalogPort.CatalogQuery(null, null, tagName,
          null, null, null, "GLOBAL_PUBLIC"));
      assertThat(matching).extracting(SkillCatalogPort.CatalogEntry::skillVersionId)
          .contains(publicVersionId);
      assertThat(matching.get(0).tags()).contains(tagName);

      repository.updateMetadata("code_quality", new SkillVersionPort.SkillMetadata(
          "Code quality", "", "PRIVATE"));
      assertThat(repository.search(new SkillCatalogPort.CatalogQuery(null, null, tagName,
          null, null, null, "GLOBAL_PUBLIC")))
          .extracting(SkillCatalogPort.CatalogEntry::skillVersionId)
          .doesNotContain(publicVersionId);
    } finally {
      repository.updateMetadata("code_quality", new SkillVersionPort.SkillMetadata(
          "Code quality", "", "PUBLIC"));
      jdbc.update("delete from llm.evaluator_skill_version_tags where skill_version_id=? and tag_id=?",
          publicVersionId, tag.id());
      jdbc.update("delete from llm.evaluator_skill_catalog_tags where tag_id=?", tag.id());
    }
  }
}
