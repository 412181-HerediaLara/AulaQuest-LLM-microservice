package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationDraftRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationLimitPolicyRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationDraftRevisionConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationLimitPolicyPort.Limits;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationLimitPolicyPort.LimitPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftProgress;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftScope;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftTimestamps;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.TargetType;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraftState;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.InvalidDataAccessApiUsageException;

/**
 * IT de los borradores privados de calibración (revisión optimista, selección fijada de recursos y
 * skills) y de las políticas de límites versionadas en el tiempo (V112), contra PostgreSQL real.
 */
class CalibrationDraftRepositoryIT extends AbstractIntegrationIT {

  @Autowired CalibrationDraftRepository drafts;
  @Autowired CalibrationLimitPolicyRepository policies;

  private final List<UUID> createdDrafts = new ArrayList<>();
  private final List<UUID> policyCourses = new ArrayList<>();

  @Test
  void createsReadsAndPagesDraftsWithTheirPinnedSelection() {
    List<UUID> skills = seededSkillVersions();
    UUID rubric = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    CalibrationDraft created = drafts.create(
        draft(UUID.randomUUID(), challenge, TargetType.CHALLENGE),
        new ResourceSelection(rubric, golden, challenge, skills));

    assertThat(created.revision()).isZero();
    assertThat(created.state()).isEqualTo(CalibrationDraftState.DRAFT);
    assertThat(created.challengeId()).isEqualTo(challenge);
    assertThat(created.consumedAt()).isNull();
    assertThat(drafts.findById(created.draftId())).contains(created);
    assertThat(drafts.findById(UUID.randomUUID())).isEmpty();
    assertThat(drafts.hasRevision(created.draftId(), 0)).isTrue();
    assertThat(drafts.hasRevision(created.draftId(), 1)).isFalse();
    assertThat(drafts.findResourceSelection(created.draftId()))
        .contains(new ResourceSelection(rubric, golden, challenge, skills));
    assertThat(drafts.findResourceSelection(UUID.randomUUID())).isEmpty();
    assertThat(drafts.countAll()).isPositive();
    assertThat(drafts.findPage(0, 100)).extracting(CalibrationDraft::draftId)
        .contains(created.draftId());
  }

  @Test
  void rejectsInvalidPagesAndInitialDrafts() {
    assertThatThrownBy(() -> drafts.findPage(-1, 10)).isInstanceOf(InvalidDataAccessApiUsageException.class);
    assertThatThrownBy(() -> drafts.findPage(0, 0)).isInstanceOf(InvalidDataAccessApiUsageException.class);
    assertThatThrownBy(() -> drafts.findPage(0, 101)).isInstanceOf(InvalidDataAccessApiUsageException.class);
    CalibrationDraft valid = draft(UUID.randomUUID(), null, TargetType.COURSE);
    ResourceSelection empty = new ResourceSelection(null, null, null, null);
    assertThatThrownBy(() -> drafts.create(null, empty))
        .isInstanceOf(InvalidDataAccessApiUsageException.class);
    assertThatThrownBy(() -> drafts.create(valid, null))
        .isInstanceOf(InvalidDataAccessApiUsageException.class);
    assertThatThrownBy(() -> drafts.create(withProgress(valid, 1, CalibrationDraftState.DRAFT, null),
        empty)).isInstanceOf(InvalidDataAccessApiUsageException.class);
    assertThatThrownBy(() -> drafts.create(
        withProgress(valid, 0, CalibrationDraftState.ABANDONED, null), empty))
        .isInstanceOf(InvalidDataAccessApiUsageException.class);
    assertThatThrownBy(() -> drafts.create(
        withProgress(valid, 0, CalibrationDraftState.CONSUMED, Instant.now()), empty))
        .isInstanceOf(InvalidDataAccessApiUsageException.class);
    UUID rolledBack = UUID.randomUUID();
    assertThatThrownBy(() -> drafts.create(draft(rolledBack, null, TargetType.COURSE),
        new ResourceSelection(UUID.randomUUID(), null, null, List.of(UUID.randomUUID()))))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThat(drafts.findById(rolledBack)).isEmpty();
  }

  @Test
  void updateReplacesTheSelectionAndBumpsTheRevisionOptimistically() {
    List<UUID> skills = seededSkillVersions();
    CalibrationDraft created = drafts.create(draft(UUID.randomUUID(), null, TargetType.COURSE),
        new ResourceSelection(UUID.randomUUID(), null, null, skills));
    UUID golden = UUID.randomUUID();

    CalibrationDraft updated = drafts.update(created.draftId(), 0, "{\"nota\":\"v2\"}",
        new ResourceSelection(null, golden, null, List.of(skills.get(0))));

    assertThat(updated.revision()).isEqualTo(1);
    assertThat(updated.baseline()).contains("v2");
    assertThat(drafts.findResourceSelection(created.draftId()))
        .contains(new ResourceSelection(null, golden, null, List.of(skills.get(0))));
    assertThatThrownBy(() -> drafts.update(created.draftId(), 0, "{}",
        new ResourceSelection(null, null, null, null)))
        .isInstanceOf(CalibrationDraftRevisionConflictException.class);
    assertThatThrownBy(() -> drafts.update(created.draftId(), 1, null,
        new ResourceSelection(null, null, null, null)))
        .isInstanceOf(InvalidDataAccessApiUsageException.class);
    assertThatThrownBy(() -> drafts.update(created.draftId(), 1, "{}", null))
        .isInstanceOf(InvalidDataAccessApiUsageException.class);
    assertThatThrownBy(() -> drafts.update(created.draftId(), -1, "{}",
        new ResourceSelection(null, null, null, null)))
        .isInstanceOf(InvalidDataAccessApiUsageException.class);
    assertThatThrownBy(() -> drafts.update(created.draftId(), Long.MAX_VALUE, "{}",
        new ResourceSelection(null, null, null, null)))
        .isInstanceOf(InvalidDataAccessApiUsageException.class);
  }

  @Test
  void consumeAndAbandonAreTerminalTransitions() {
    ResourceSelection none = new ResourceSelection(null, null, null, null);
    CalibrationDraft toConsume =
        drafts.create(draft(UUID.randomUUID(), null, TargetType.COURSE), none);
    CalibrationDraft toAbandon =
        drafts.create(draft(UUID.randomUUID(), null, TargetType.COURSE), none);

    CalibrationDraft consumed = drafts.consume(toConsume.draftId(), 0);
    CalibrationDraft abandoned = drafts.abandon(toAbandon.draftId(), 0);

    assertThat(consumed.state()).isEqualTo(CalibrationDraftState.CONSUMED);
    assertThat(consumed.consumedAt()).isNotNull();
    assertThat(abandoned.state()).isEqualTo(CalibrationDraftState.ABANDONED);
    assertThat(abandoned.consumedAt()).isNull();
    assertThatThrownBy(() -> drafts.consume(toConsume.draftId(), 1))
        .isInstanceOf(CalibrationDraftRevisionConflictException.class);
    assertThatThrownBy(() -> drafts.abandon(UUID.randomUUID(), 0))
        .isInstanceOf(CalibrationDraftRevisionConflictException.class);
  }

  @Test
  void limitPoliciesAreVersionedPerScopeAndResolvedByInstant() {
    UUID course = UUID.randomUUID();
    policyCourses.add(course);
    Instant start = Instant.now().minus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MILLIS);
    Limits firstLimits = new Limits(3, 4096L, 8000L, 10, 60);
    LimitPolicy first = policies.saveVersion(
        new LimitPolicy(UUID.randomUUID(), course, firstLimits, start, null), TEACHER, " alta ");
    Instant secondStart = start.plus(1, ChronoUnit.DAYS);
    Limits secondLimits = new Limits(5, null, null, null, null);
    LimitPolicy second = policies.saveVersion(
        new LimitPolicy(UUID.randomUUID(), course, secondLimits, secondStart, null), TEACHER,
        "ajuste");

    assertThat(policies.findEffective(course, start.plusSeconds(60)))
        .hasValueSatisfying(found -> {
          assertThat(found.policyId()).isEqualTo(first.policyId());
          assertThat(found.limits()).isEqualTo(firstLimits);
          assertThat(found.effectiveTo()).isEqualTo(secondStart);
        });
    assertThat(policies.findEffective(course, Instant.now()))
        .hasValueSatisfying(found -> {
          assertThat(found.policyId()).isEqualTo(second.policyId());
          assertThat(found.maxSkillCount()).isEqualTo(5);
          assertThat(found.maxSkillBytes()).isNull();
          assertThat(found.effectiveTo()).isNull();
        });
    assertThat(jdbc.queryForObject("select reason from llm.calibration_policies where policy_id=?",
        String.class, first.policyId())).isEqualTo("alta");

    assertThatThrownBy(() -> policies.saveVersion(
        new LimitPolicy(UUID.randomUUID(), course, secondLimits, secondStart, null), TEACHER, "x"))
        .isInstanceOf(InvalidDataAccessApiUsageException.class)
        .hasMessageContaining("must start after");
    assertThatThrownBy(() -> policies.findEffective(course, null))
        .isInstanceOf(InvalidDataAccessApiUsageException.class);
  }

  @Test
  void limitPolicyWritesRequireActorReasonAndAnOpenEndedVersion() {
    UUID course = UUID.randomUUID();
    Instant now = Instant.now();
    Limits limits = new Limits(1, 1L, 1L, 1, 1);
    LimitPolicy valid = new LimitPolicy(UUID.randomUUID(), course, limits, now, null);

    assertThatThrownBy(() -> policies.saveVersion(null, TEACHER, "r"))
        .isInstanceOf(InvalidDataAccessApiUsageException.class);
    assertThatThrownBy(() -> policies.saveVersion(valid, null, "r"))
        .isInstanceOf(InvalidDataAccessApiUsageException.class);
    assertThatThrownBy(() -> policies.saveVersion(valid, TEACHER, null))
        .isInstanceOf(InvalidDataAccessApiUsageException.class);
    assertThatThrownBy(() -> policies.saveVersion(valid, TEACHER, "  "))
        .isInstanceOf(InvalidDataAccessApiUsageException.class);
    assertThatThrownBy(() -> policies.saveVersion(valid, TEACHER, "r".repeat(501)))
        .isInstanceOf(InvalidDataAccessApiUsageException.class);
    assertThatThrownBy(() -> policies.saveVersion(
        new LimitPolicy(UUID.randomUUID(), course, limits, now, now.plusSeconds(5)), TEACHER, "r"))
        .isInstanceOf(InvalidDataAccessApiUsageException.class);
    assertThat(policies.findEffective(course, now).map(LimitPolicy::courseId).orElse(null))
        .isNull();
  }

  @AfterEach
  void cleanUp() {
    for (UUID draft : createdDrafts) {
      jdbc.update("delete from llm.calibration_draft_skills where draft_id=?", draft);
      jdbc.update("delete from llm.calibration_draft_resources where draft_id=?", draft);
      jdbc.update("delete from llm.calibration_drafts where draft_id=?", draft);
    }
    for (UUID course : policyCourses) {
      jdbc.update("delete from llm.calibration_policies where course_id=?", course);
    }
  }

  private List<UUID> seededSkillVersions() {
    List<UUID> ids = jdbc.queryForList("select skill_version_id from llm.evaluator_skill_versions"
        + " order by skill_version_id limit 2", UUID.class);
    assertThat(ids).hasSize(2);
    return ids;
  }

  private CalibrationDraft draft(UUID id, UUID challenge, TargetType target) {
    createdDrafts.add(id);
    Instant now = Instant.now().minus(5, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS);
    return new CalibrationDraft(
        new DraftIdentity(id, new DraftScope(UUID.randomUUID(), challenge), target, TEACHER),
        new DraftProgress(0, CalibrationDraftState.DRAFT, "{}"),
        new DraftTimestamps(now, now, null));
  }

  private static CalibrationDraft withProgress(CalibrationDraft draft, long revision,
      CalibrationDraftState state, Instant consumedAt) {
    return new CalibrationDraft(draft.identity(),
        new DraftProgress(revision, state, draft.baseline()),
        new DraftTimestamps(draft.createdAt(), draft.updatedAt(), consumedAt));
  }
}
