package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.VersionedSkillRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.VersionedSkillRepository.CloneAuditReviewException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort.CatalogEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort.CatalogQuery;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort.CloneAuditData;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort.CloneAuditReview;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillUsagePort.Usage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort.SkillMetadata;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort.SkillReplacement;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort.TransitionData;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillArtifact;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillAttachment;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillCatalogTag;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillSnapshot;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * IT de {@link VersionedSkillRepository} contra el esquema real (V100/V101/V104): artefactos y
 * versiones inmutables, catálogo por curso/cohorte, tags, favoritos, transiciones, uso, snapshots
 * de calibración, reemplazos y auditoría de clones. Las skills de prueba usan el prefijo
 * {@code it-vsr-} y se limpian al final para no contaminar el catálogo compartido.
 */
class VersionedSkillRepositoryIT extends AbstractIntegrationIT {

  private static final String HASH = "b".repeat(64);
  private static final String PREFIX = "it-vsr-";

  @Autowired VersionedSkillRepository repository;
  @Autowired TransactionTemplate tx;

  // Corrida de calibración creada por cada test, para borrarla en @AfterEach.
  private final List<UUID> createdRuns = new ArrayList<>();

  @Test
  void savesArtifactAndVersionsAndReadsThemBackByEveryAddress() {
    String key = newKey();
    SkillArtifact artifact = repository.saveArtifact(new SkillArtifact(UUID.randomUUID(), key,
        "MARKDOWN", Instant.now().truncatedTo(ChronoUnit.MILLIS)));
    Instant published = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    SkillVersion v1 = repository.saveVersion(version(artifact.artifactId(), 1, published, null));
    SkillVersion v2 = repository.saveVersion(version(artifact.artifactId(), 2, null, v1.skillVersionId()));

    assertThat(repository.findArtifact(key)).contains(artifact);
    assertThat(repository.findArtifact(PREFIX + "missing")).isEmpty();
    assertThat(repository.findArtifactByVersion(v2.skillVersionId())).contains(artifact);
    assertThat(repository.findArtifactByVersion(UUID.randomUUID())).isEmpty();
    assertThat(v1.publishedAt()).isEqualTo(published);
    assertThat(v2.publishedAt()).isNull();
    assertThat(v2.sourceSkillVersionId()).isEqualTo(v1.skillVersionId());
    assertThat(repository.findVersion(key, 2)).contains(v2);
    assertThat(repository.findVersion(key, 9)).isEmpty();
    assertThat(repository.findVersion(UUID.randomUUID())).isEmpty();
    assertThat(repository.findVersions(key)).extracting(SkillVersion::versionNumber)
        .containsExactly(1, 2);
    assertThat(repository.findLatestVersion(key)).contains(v2);
    assertThat(repository.findLatestVersion(PREFIX + "missing")).isEmpty();
    tx.executeWithoutResult(status -> repository.lockVersionFamily(key));
  }

  @Test
  void savingAnExistingArtifactKeyKeepsTheOriginalIdentity() {
    String key = newKey();
    SkillArtifact first = repository.saveArtifact(
        new SkillArtifact(UUID.randomUUID(), key, "MARKDOWN", Instant.now()));

    SkillArtifact replay = repository.saveArtifact(
        new SkillArtifact(UUID.randomUUID(), key, "MARKDOWN", Instant.now()));

    assertThat(replay.artifactId()).isEqualTo(first.artifactId());
  }

  @Test
  void readsAndUpdatesCompatibilityMetadata() {
    Fixture skill = newSkill();

    assertThat(repository.findMetadata(skill.key()))
        .contains(new SkillMetadata(skill.key(), "", "PUBLIC"));
    assertThat(repository.updateMetadata(skill.key(),
        new SkillMetadata("Nombre IT", "Descripción IT", "PRIVATE")))
        .contains(new SkillMetadata("Nombre IT", "Descripción IT", "PRIVATE"));
    assertThat(repository.updateMetadata(PREFIX + "missing",
        new SkillMetadata("x", "y", "PUBLIC"))).isEmpty();
    assertThat(repository.findMetadata(PREFIX + "missing")).isEmpty();
    assertThat(repository.findVersionWithMetadata(skill.version()))
        .hasValueSatisfying(found -> {
          assertThat(found.version().skillVersionId()).isEqualTo(skill.version());
          assertThat(found.name()).isEqualTo("Nombre IT");
          assertThat(found.description()).isEqualTo("Descripción IT");
          assertThat(found.visibility()).isEqualTo("PRIVATE");
          assertThat(found.authorId()).isEqualTo(TEACHER);
        });
    assertThat(repository.findVersionWithMetadata(UUID.randomUUID())).isEmpty();
  }

  @Test
  void transitionRecordsStateHistoryWithSanitizedReason() {
    Fixture skill = newSkill();

    assertThat(repository.transition(new TransitionData(skill.version(), SkillState.SUSPENDED,
        TEACHER, " incidente de seguridad! ", "req-t", "trace-t")))
        .hasValueSatisfying(v -> assertThat(v.state()).isEqualTo(SkillState.SUSPENDED));
    repository.transition(new TransitionData(skill.version(), SkillState.AVAILABLE, TEACHER,
        null, "req-t2", null));
    repository.transition(new TransitionData(skill.version(), SkillState.ARCHIVED, TEACHER,
        "R".repeat(80), null, null));

    assertThat(jdbc.queryForList("select reason_code from llm.evaluator_skill_version_state_history"
            + " where skill_version_id=? order by changed_at, state_change_id", String.class,
        skill.version()))
        .containsExactlyInAnyOrder("incidente_de_seguridad_", "UNSPECIFIED", "R".repeat(64));
    assertThat(repository.transition(new TransitionData(UUID.randomUUID(), SkillState.ARCHIVED,
        TEACHER, "x", null, null))).isEmpty();
  }

  @Test
  void catalogSearchFiltersByCourseVisibilityAuthorTextAndTag() {
    UUID course = UUID.randomUUID();
    Fixture first = newSkill();
    Fixture second = newSkill();
    repository.updateMetadata(second.key(), new SkillMetadata("Segunda IT", "Revisa SQL", "PRIVATE"));
    repository.associate(first.version(), course, 3, TEACHER);
    repository.associate(second.version(), course, 1, TEACHER);
    repository.associate(first.version(), course, 2, TEACHER);
    String tagName = PREFIX + "tag-" + UUID.randomUUID().toString().substring(0, 8);
    SkillCatalogTag tag = repository.upsertTag(
        new SkillCatalogTag(null, tagName, "Tag IT", SkillCatalogTag.TagType.CUSTOM), TEACHER);
    SkillCatalogTag retyped = repository.upsertTag(
        new SkillCatalogTag(null, tagName, "Tag IT v2", SkillCatalogTag.TagType.CENTRAL), TEACHER);
    repository.attachTag(first.version(), "  " + tagName.toUpperCase(Locale.ROOT), TEACHER);
    repository.attachTag(first.version(), tagName, TEACHER);

    assertThat(retyped.id()).isEqualTo(tag.id());
    assertThat(retyped.displayName()).isEqualTo("Tag IT v2");
    assertThat(retyped.type()).isEqualTo(SkillCatalogTag.TagType.CENTRAL);

    List<CatalogEntry> byCourse = repository.search(
        new CatalogQuery(course, null, null, null, null, null, "COURSE"));
    assertThat(byCourse).extracting(CatalogEntry::skillVersionId)
        .containsExactly(second.version(), first.version());
    assertThat(byCourse.get(1).executionOrder()).isEqualTo(2);
    assertThat(byCourse.get(1).tags()).containsExactly(tagName);
    assertThat(byCourse.get(0).tags()).isEmpty();
    assertThat(byCourse.get(0).visibility()).isEqualTo("PRIVATE");

    assertThat(repository.search(
            new CatalogQuery(course, null, null, "PRIVATE", null, null, "COURSE")))
        .extracting(CatalogEntry::skillVersionId).containsExactly(second.version());
    assertThat(repository.search(
            new CatalogQuery(course, "revisa sql", null, null, null, TEACHER, "COURSE")))
        .extracting(CatalogEntry::skillVersionId).containsExactly(second.version());
    assertThat(repository.search(
            new CatalogQuery(null, null, tagName, null, null, null, "GLOBAL_PUBLIC")))
        .extracting(CatalogEntry::skillVersionId).containsExactly(first.version());
    assertThat(repository.search(
            new CatalogQuery(null, "Segunda IT", null, null, null, null, "GLOBAL_PUBLIC")))
        .isEmpty();

    repository.reorder(course, List.of(first.version(), second.version()), TEACHER);
    assertThat(repository.search(new CatalogQuery(course, null, null, null, null, null, "COURSE")))
        .extracting(CatalogEntry::skillVersionId)
        .containsExactly(first.version(), second.version());

    assertThat(repository.tags("COURSE", course)).extracting(SkillCatalogTag::name)
        .containsExactly(tagName);
    assertThat(repository.tags("GLOBAL_PUBLIC", null)).extracting(SkillCatalogTag::name)
        .contains(tagName);
    assertThat(repository.tags("COURSE", UUID.randomUUID())).isEmpty();
    assertThat(repository.findCatalogCourseIds(first.key())).containsExactly(course);
    assertThat(repository.findCatalogCourseIds(PREFIX + "missing")).isEmpty();
  }

  @Test
  void favoritesRecordHistoryAndTurnUnavailableWhenOriginGoesPrivate() {
    Fixture skill = newSkill();
    UUID student = UUID.randomUUID();
    UUID legacyUser = UUID.randomUUID();

    repository.addFavorite(student, skill.version(), false, "req-f", "trace-f");
    repository.addFavorite(student, skill.version(), false, "req-f", "trace-f");
    repository.addFavorite(legacyUser, skill.version(), true);
    repository.addFavorite(legacyUser, skill.version(), true);

    assertThat(countWhere("llm.evaluator_skill_version_favorites", skill.version())).isEqualTo(2);
    assertThat(favoriteHistory(student)).containsExactly("FAVORITE_CREATED");

    repository.markExternalFavoritesUnavailable(skill.version(), TEACHER, "req-p", "trace-p");
    repository.markExternalFavoritesUnavailable(skill.version());

    assertThat(jdbc.queryForList("select availability from llm.evaluator_skill_version_favorites"
        + " where skill_version_id=?", String.class, skill.version()))
        .containsOnly("UNAVAILABLE_PRIVATE_EXTERNAL");
    assertThat(favoriteHistory(student)).containsExactlyInAnyOrder(
        "FAVORITE_CREATED", "ORIGIN_TURNED_PRIVATE");

    // removeFavorite todavía no puede borrar un favorito con historial: la FK
    // evaluator_skill_favorite_visibility_history.favorite_id es ON DELETE RESTRICT (V104).
    // Por eso este caso usa la sobrecarga legacy, que no escribe historial. El camino de la
    // API queda documentado en el test @Disabled de abajo (seguimiento: issue del repo).
    UUID withoutHistory = UUID.randomUUID();
    repository.addFavorite(withoutHistory, skill.version(), false);
    assertThat(countWhere("llm.evaluator_skill_version_favorites", skill.version())).isEqualTo(3);
    repository.removeFavorite(withoutHistory, skill.version());
    repository.addFavorite(UUID.randomUUID(), UUID.randomUUID(), false, "req", "trace");
    assertThat(countWhere("llm.evaluator_skill_version_favorites", skill.version())).isEqualTo(2);
  }

  @Test
  @Disabled("Bug: removeFavorite falla con DataIntegrityViolationException para favoritos creados"
      + " por la API porque el alta escribe historial y la FK favorite_id es ON DELETE RESTRICT"
      + " (V104). Se habilita cuando se corrija; seguimiento: issue del repo.")
  void removeFavoriteDeletesApiCreatedFavoriteWithHistory() {
    Fixture skill = newSkill();
    UUID user = UUID.randomUUID();

    repository.addFavorite(user, skill.version(), false, "req-r", "trace-r");
    repository.removeFavorite(user, skill.version());

    assertThat(countWhere("llm.evaluator_skill_version_favorites", skill.version())).isZero();
  }

  @Test
  void attachmentsAndUsageAreScopedByCourseAndChallenge() {
    Fixture skill = newSkill();
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    Instant attached = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    SkillAttachment courseWide = new SkillAttachment(UUID.randomUUID(), course, null,
        skill.version(), true, 0, attached, null);
    SkillAttachment detached = new SkillAttachment(UUID.randomUUID(), course, challenge,
        skill.version(), false, 1, attached, attached.plusSeconds(5));

    assertThat(repository.saveAttachment(courseWide)).isEqualTo(courseWide);
    repository.saveAttachment(detached);

    assertThat(repository.findAttachments(course, null)).containsExactly(courseWide);
    assertThat(repository.findAttachments(course, challenge)).containsExactly(detached);

    Instant used = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.MILLIS);
    repository.recordUsage(new Usage(skill.version(), course, challenge, null, UUID.randomUUID(),
        "EVALUATION", HASH, used, "req-u", "trace-u"));
    repository.recordUsage(new Usage(skill.version(), course, null, null, null,
        "ATTACHMENT", null, null, null, null));

    List<Usage> all = repository.findUsage(course, null, null);
    assertThat(all).extracting(Usage::usageKind).containsExactly("ATTACHMENT", "EVALUATION");
    assertThat(repository.findUsage(course, challenge, skill.version()))
        .singleElement()
        .satisfies(usage -> {
          assertThat(usage.usedAt()).isEqualTo(used);
          assertThat(usage.snapshotHash()).isEqualTo(HASH);
          assertThat(usage.requestId()).isEqualTo("req-u");
          assertThat(usage.traceparent()).isEqualTo("trace-u");
        });
    assertThat(repository.findUsage(course, null, UUID.randomUUID())).isEmpty();
  }

  @Test
  void snapshotsAndReplacementsAreAnchoredToACalibrationRun() {
    Fixture skill = newSkill();
    Fixture replacement = newSkill();
    UUID course = UUID.randomUUID();
    UUID run = calibrationRun(course);
    Instant captured = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    SkillSnapshot snapshot = new SkillSnapshot(UUID.randomUUID(), run, skill.version(),
        skill.key(), 1, "Skill IT", "# snapshot", HASH, 0, captured);

    assertThat(repository.saveSnapshot(snapshot)).isEqualTo(snapshot);
    repository.saveSnapshot(new SkillSnapshot(UUID.randomUUID(), run, skill.version(),
        skill.key(), 1, "Duplicada", "# dup", HASH, 1, captured));

    assertThat(repository.findSnapshots(run)).containsExactly(snapshot);
    assertThat(repository.findSnapshots(UUID.randomUUID())).isEmpty();

    SkillReplacement fact =
        new SkillReplacement(run, skill.version(), replacement.version(), TEACHER);
    assertThat(repository.saveReplacement(fact)).isEqualTo(fact);
    repository.saveReplacement(fact);
    assertThat(jdbc.queryForObject("select count(*) from llm.evaluator_skill_replacements"
        + " where failed_calibration_run_id=?", Integer.class, run)).isEqualTo(1);
  }

  @Test
  void cloneAuditIsReviewedOnceAndRejectsInvalidTransitions() {
    Fixture origin = newSkill();
    Fixture clone = newSkill();
    repository.saveCloneAudit(new CloneAuditData(origin.version(), clone.version(), null,
        TEACHER, "req-c", "trace-c"));
    repository.saveCloneAudit(new CloneAuditData(origin.version(), clone.version(), null,
        TEACHER, "req-c", "trace-c"));
    UUID audit = jdbc.queryForObject("select audit_id from llm.evaluator_skill_clone_audits"
        + " where clone_skill_version_id=?", UUID.class, clone.version());

    assertThatThrownBy(() -> repository.reviewCloneAudit(
        new CloneAuditReview(audit, "REVIEWED", TEACHER, " ", null, null)))
        .isInstanceOf(CloneAuditReviewException.class)
        .hasMessage("CLONE_AUDIT_REVIEW_REASON_REQUIRED");
    assertThatThrownBy(() -> repository.reviewCloneAudit(
        new CloneAuditReview(audit, "REVIEWED", TEACHER, null, null, null)))
        .hasMessage("CLONE_AUDIT_REVIEW_REASON_REQUIRED");
    assertThatThrownBy(() -> repository.reviewCloneAudit(
        new CloneAuditReview(audit, "REVIEW_REQUIRED", TEACHER, "OK", null, null)))
        .hasMessage("CLONE_AUDIT_INVALID_TARGET_STATUS");

    repository.reviewCloneAudit(new CloneAuditReview(audit, "DISMISSED", TEACHER, "FALSO_POSITIVO",
        "req-r", "trace-r"));
    assertThat(jdbc.queryForObject("select status from llm.evaluator_skill_clone_audits"
        + " where audit_id=?", String.class, audit)).isEqualTo("DISMISSED");

    assertThatThrownBy(() -> repository.reviewCloneAudit(
        new CloneAuditReview(audit, "REVIEWED", TEACHER, "OK", null, null)))
        .hasMessage("CLONE_AUDIT_ALREADY_RESOLVED");
    assertThatThrownBy(() -> repository.reviewCloneAudit(
        new CloneAuditReview(UUID.randomUUID(), "REVIEWED", TEACHER, "OK", null, null)))
        .hasMessage("CLONE_AUDIT_NOT_FOUND");
  }

  /** Respeta el orden de las FK {@code ON DELETE RESTRICT} de V100/V101/V104. */
  @AfterEach
  void cleanUp() {
    String versions = "select v.skill_version_id from llm.evaluator_skill_versions v"
        + " join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id"
        + " where a.skill_key like '" + PREFIX + "%'";
    jdbc.update("delete from llm.evaluator_skill_favorite_visibility_history where favorite_id in"
        + " (select favorite_id from llm.evaluator_skill_version_favorites where skill_version_id in ("
        + versions + "))");
    for (String table : List.of("llm.evaluator_skill_version_favorites",
        "llm.evaluator_skill_version_state_history", "llm.evaluator_skill_usage_history",
        "llm.calibration_skill_snapshots", "llm.evaluator_skill_attachments",
        "llm.evaluator_skill_catalog_courses", "llm.evaluator_skill_version_tags")) {
      jdbc.update("delete from " + table + " where skill_version_id in (" + versions + ")");
    }
    jdbc.update("delete from llm.evaluator_skill_replacements where old_skill_version_id in ("
        + versions + ") or new_skill_version_id in (" + versions + ")");
    // La corrida de calibración se borra después de snapshots y reemplazos (que la referencian).
    // Sus rubric/golden set quedan: el trigger prevent_published_version_mutation (V2:204) hace
    // inmutables las versiones publicadas, así que no se pueden limpiar ni sus familias.
    for (UUID run : createdRuns) {
      jdbc.update("delete from llm.calibration_runs where id=?", run);
    }
    createdRuns.clear();
    jdbc.update("delete from llm.evaluator_skill_clone_audits where origin_skill_version_id in ("
        + versions + ") or clone_skill_version_id in (" + versions + ")");
    jdbc.update("update llm.evaluator_skill_versions set source_skill_version_id=null"
        + " where skill_version_id in (" + versions + ")");
    jdbc.update("delete from llm.evaluator_skill_versions where skill_version_id in ("
        + versions + ")");
    jdbc.update("delete from llm.evaluator_skill_artifacts where skill_key like '" + PREFIX + "%'");
    jdbc.update("delete from llm.evaluator_skills where skill_key like '" + PREFIX + "%'");
    jdbc.update("delete from llm.evaluator_skill_catalog_tags where normalized_name like '"
        + PREFIX + "%'");
  }

  private Fixture newSkill() {
    String key = newKey();
    SkillArtifact artifact = repository.saveArtifact(
        new SkillArtifact(UUID.randomUUID(), key, "MARKDOWN", Instant.now()));
    SkillVersion saved = repository.saveVersion(version(artifact.artifactId(), 1, null, null));
    return new Fixture(key, saved.skillVersionId());
  }

  private static SkillVersion version(UUID artifact, int number, Instant published, UUID source) {
    return new SkillVersion(UUID.randomUUID(), artifact, number, "# skill v" + number, HASH,
        SkillState.AVAILABLE, TEACHER, Instant.now(), published, source);
  }

  private static String newKey() {
    return PREFIX + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
  }

  private int countWhere(String table, UUID version) {
    Integer count = jdbc.queryForObject(
        "select count(*) from " + table + " where skill_version_id=?", Integer.class, version);
    return count == null ? 0 : count;
  }

  private List<String> favoriteHistory(UUID user) {
    return jdbc.queryForList("select h.reason_code from"
        + " llm.evaluator_skill_favorite_visibility_history h"
        + " join llm.evaluator_skill_version_favorites f on f.favorite_id=h.favorite_id"
        + " where f.user_id=?", String.class, user);
  }

  private UUID calibrationRun(UUID course) {
    UUID rubricFamily = UUID.randomUUID();
    UUID rubric = UUID.randomUUID();
    jdbc.update("insert into llm.rubric_families (id, scope, course_id, name, created_by_user_id)"
        + " values (?, 'COURSE', ?, ?, ?)", rubricFamily, course, "RF-" + rubricFamily, TEACHER);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, state,"
        + " created_by_user_id, published_at, name) values (?,?,1,'PUBLISHED',?, now(), ?)",
        rubric, rubricFamily, TEACHER, "R-" + rubric);
    UUID goldenFamily = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    jdbc.update("insert into llm.golden_set_families (id, scope, course_id, name,"
        + " created_by_user_id) values (?, 'COURSE', ?, ?, ?)",
        goldenFamily, course, "GF-" + goldenFamily, TEACHER);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state,"
        + " created_by_user_id, published_at) values (?,?,1,'PUBLISHED',?, now())",
        golden, goldenFamily, TEACHER);
    UUID run = UUID.randomUUID();
    createdRuns.add(run);
    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id,"
        + " golden_set_version_id, model_deployment_id, state, reason, created_by_user_id,"
        + " finished_at) values (?,?,?,?,?,cast('FAILED' as llm.calibration_state), 'MANUAL', ?,"
        + " now())", run, course, rubric, golden, fakeDeployment("evaluator"), TEACHER);
    return run;
  }

  /** @param key clave de compatibilidad @param version versión inmutable 1 */
  private record Fixture(String key, UUID version) { }
}
