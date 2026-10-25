package ar.edu.utn.frc.tup.piv.llm.application.skill;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ContextBudgetEstimator;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillAuthorizationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillCatalogTag;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillContextBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillContentRejected;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class SkillCatalogUseCasesTest {
  private final SkillCatalogPort catalog = mock(SkillCatalogPort.class);
  private final SkillVersionPort versions = mock(SkillVersionPort.class);
  private final UUID actorId = UUID.randomUUID();
  private final SkillMarkdownSanitizer sanitizer = new SkillMarkdownSanitizer(
      SkillMarkdownSanitizer.defaultPolicy(4096));

  @Test
  void catalogDelegatesSearchAndReorder() {
    SkillCatalogQueryService service = new SkillCatalogQueryService(catalog);
    SkillCatalogPort.CatalogQuery query = new SkillCatalogPort.CatalogQuery(null, "rubric",
        null, "PUBLIC", null, null, "GLOBAL_PUBLIC");
    service.search(query);
    service.reorder(UUID.randomUUID(), java.util.List.of(UUID.randomUUID()), actorId);
    verify(catalog).search(query);
    verify(catalog).reorder(any(), any(), any());
  }

  @Test
  void clonePersistsIndependentVersionAndAudit() {
    UUID sourceId = UUID.randomUUID();
    SkillVersion source = version(sourceId, SkillState.AVAILABLE);
    when(versions.findVersion(sourceId)).thenReturn(java.util.Optional.of(source));
    when(versions.findVersionWithMetadata(sourceId)).thenReturn(java.util.Optional.of(
        new SkillVersionPort.SkillVersionWithMetadata(source, "Public", "", "PUBLIC", actorId)));
    when(versions.saveArtifact(any())).thenAnswer(invocation -> invocation.getArgument(0));
    when(versions.saveVersion(any())).thenAnswer(invocation -> invocation.getArgument(0));
    SkillVersion result = new SkillCloneService(versions, catalog, sanitizer).clone(sourceId, "copy", actorId,
        "req", "trace");
    assertThat(result.sourceSkillVersionId()).isEqualTo(sourceId);
    verify(catalog).saveCloneAudit(any());
  }

  @Test
  void cloneRejectsUnavailableSource() {
    UUID sourceId = UUID.randomUUID();
    SkillVersion unavailable = version(sourceId, SkillState.ARCHIVED);
    when(versions.findVersion(sourceId)).thenReturn(java.util.Optional.of(unavailable));
    when(versions.findVersionWithMetadata(sourceId)).thenReturn(java.util.Optional.of(
        new SkillVersionPort.SkillVersionWithMetadata(unavailable, "Archived", "", "PUBLIC", actorId)));
    assertThatThrownBy(() -> new SkillCloneService(versions, catalog, sanitizer).clone(sourceId, "copy", actorId,
        "req", "trace"))
        .satisfies(error -> assertCoded(
            error, "LLM_SKILL_SOURCE_NOT_AVAILABLE", HttpStatus.CONFLICT))
        .hasMessage("SKILL_SOURCE_NOT_AVAILABLE");
  }

  @Test
  void cloneRejectsPrivateSource() {
    UUID sourceId = UUID.randomUUID();
    SkillVersion source = version(sourceId, SkillState.AVAILABLE);
    when(versions.findVersion(sourceId)).thenReturn(java.util.Optional.of(source));
    when(versions.findVersionWithMetadata(sourceId)).thenReturn(java.util.Optional.of(
        new SkillVersionPort.SkillVersionWithMetadata(source, "Private", "", "PRIVATE", actorId)));

    assertThatThrownBy(() -> new SkillCloneService(versions, catalog, sanitizer).clone(sourceId, "copy", actorId,
        "req", "trace"))
        .satisfies(error -> assertCoded(error, "LLM_SKILL_SOURCE_NOT_PUBLIC",
            HttpStatus.CONFLICT, Map.of("visibility", "PRIVATE")))
        .hasMessage("SKILL_SOURCE_NOT_PUBLIC");
  }

  @Test
  void cloneRejectsUnsafeSourceBeforePersistingRawContent() {
    UUID sourceId = UUID.randomUUID();
    SkillVersion source = new SkillVersion(sourceId, UUID.randomUUID(), 1,
        "<script>alert('xss')</script>\n![image](https://evil.example/payload)", "stale",
        SkillState.AVAILABLE, actorId, Instant.now(), null, null);
    when(versions.findVersion(sourceId)).thenReturn(java.util.Optional.of(source));
    when(versions.findVersionWithMetadata(sourceId)).thenReturn(java.util.Optional.of(
        new SkillVersionPort.SkillVersionWithMetadata(source, "Public", "", "PUBLIC", actorId)));

    assertThatThrownBy(() -> new SkillCloneService(versions, catalog, sanitizer).clone(sourceId,
        "copy", actorId, "req", "trace"))
        .isInstanceOf(SkillContentRejected.class);
    org.mockito.Mockito.verify(versions, org.mockito.Mockito.never()).saveArtifact(any());
    org.mockito.Mockito.verify(versions, org.mockito.Mockito.never()).saveVersion(any());
  }

  @Test
  void cloneAuditFlagWritesReviewRequiredAndPreservesCloneState() {
    CloneAuditService service = new CloneAuditService(catalog);
    UUID origin = UUID.randomUUID();
    UUID clone = UUID.randomUUID();
    UUID actor = UUID.randomUUID();
    service.flagClonesForAudit(new CloneAuditService.FlagClonesForAudit(origin, clone,
        UUID.randomUUID(), actor, "request", "trace"));
    var audit = org.mockito.ArgumentCaptor.forClass(SkillCatalogPort.CloneAuditData.class);
    verify(catalog).saveCloneAudit(audit.capture());
    assertThat(audit.getValue().originSkillVersionId()).isEqualTo(origin);
    assertThat(audit.getValue().cloneSkillVersionId()).isEqualTo(clone);
    assertThat(audit.getValue().markedByUserId()).isEqualTo(actor);
    assertThat(audit.getValue().requestId()).isEqualTo("request");
  }

  @Test
  void cloneAuditReviewRequiresReasonAndAllowsOnlyResolutionStates() {
    CloneAuditService service = new CloneAuditService(catalog);
    UUID audit = UUID.randomUUID();
    UUID actor = UUID.randomUUID();
    service.reviewCloneAudit(new CloneAuditService.ReviewCloneAudit(audit, "REVIEWED", actor,
        "confirmed", "request", "trace"));
    verify(catalog).reviewCloneAudit(new SkillCatalogPort.CloneAuditReview(audit, "REVIEWED",
        actor, "confirmed", "request", "trace"));
    service.reviewCloneAudit(new CloneAuditService.ReviewCloneAudit(audit, "DISMISSED", actor,
        "false-positive", "request", "trace"));
    verify(catalog).reviewCloneAudit(new SkillCatalogPort.CloneAuditReview(audit, "DISMISSED",
        actor, "false-positive", "request", "trace"));
    assertThatThrownBy(() -> service.reviewCloneAudit(new CloneAuditService.ReviewCloneAudit(
        audit, "REVIEW_REQUIRED", actor, "again", "request", "trace")))
        .isInstanceOf(CloneAuditService.CloneAuditReviewException.class)
        .hasMessage("CLONE_AUDIT_INVALID_TARGET_STATUS");
    assertThatThrownBy(() -> service.reviewCloneAudit(new CloneAuditService.ReviewCloneAudit(
        audit, "DISMISSED", actor, " ", "request", "trace")))
        .isInstanceOf(CloneAuditService.CloneAuditReviewException.class)
        .hasMessage("CLONE_AUDIT_REVIEW_REASON_REQUIRED");
  }

  @Test
  void privateTransitionMarksExternalFavoritesUnavailable() {
    when(versions.updateMetadata("source", new SkillVersionPort.SkillMetadata(
        "Source", "Description", "PRIVATE"))).thenReturn(java.util.Optional.of(
            new SkillVersionPort.SkillMetadata("Source", "Description", "PRIVATE")));
    when(versions.findLatestVersion("source")).thenReturn(java.util.Optional.of(
        version(UUID.randomUUID(), SkillState.AVAILABLE)));

    new SkillVisibilityService(versions).change("source", "Source", "Description", "PRIVATE");

    verify(versions).markExternalFavoritesUnavailable(any());
  }

  @Test
  void promotionRequiresAdminAndBudgetDelegates() {
    SkillAuthorizationPort authority = mock(SkillAuthorizationPort.class);
    CallerIdentity caller = new CallerIdentity("gateway", actorId, "req", "trace");
    when(authority.isAdmin(actorId, caller)).thenReturn(true);
    SkillCatalogTag tag = new SkillCatalogTag(UUID.randomUUID(), "rubric", "Rubric",
        SkillCatalogTag.TagType.CENTRAL);
    when(catalog.upsertTag(any(), any())).thenReturn(tag);
    assertThat(new SkillTagService(catalog, authority).promote("rubric", "Rubric", actorId, caller))
        .isEqualTo(tag);

    ContextBudgetEstimator estimator = mock(ContextBudgetEstimator.class);
    SkillContextBudget budget = new SkillContextBudget("gpt-4", 2, 10, Map.of("skills", 2L), true);
    when(estimator.estimate("gpt-4", Map.of("skills", "safe"), 10)).thenReturn(budget);
    assertThat(new SkillContextBudgetService(estimator, 10).estimate("gpt-4",
        Map.of("skills", "safe"))).isEqualTo(budget);
  }

  private SkillVersion version(UUID id, SkillState state) {
    return new SkillVersion(id, UUID.randomUUID(), 1, "# safe", "hash", state, actorId,
        Instant.now(), null, null);
  }
}
