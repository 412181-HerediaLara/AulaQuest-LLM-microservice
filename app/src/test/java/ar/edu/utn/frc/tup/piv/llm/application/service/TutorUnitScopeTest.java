package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorRagContextPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorRagContextPort.RagContext;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportAssessment;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Pruebas unitarias para el acotamiento de alcance por unidad del tutor (HU 11990).
 * Verifica que la huella sea retrocompatible sin sección y distinga la sección cuando está presente,
 * y que el lookup de material invoque la sobrecarga correcta de {@link TutorRagContextPort}. */
class TutorUnitScopeTest {

  private static final UUID ATTEMPT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final UUID CHALLENGE_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
  private static final UUID COHORT_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
  private static final UUID LEARNER_ID = UUID.fromString("44444444-4444-4444-4444-444444444444");
  private static final UUID CONVERSATION_ID = UUID.fromString("55555555-5555-5555-5555-555555555555");
  private static final UUID SECTION_ID = UUID.fromString("66666666-6666-6666-6666-666666666666");
  private static final String MESSAGE = "¿Cómo resuelvo la recursión?";
  private static final String RISK_LEVEL = "low";

  @Test
  void fingerprintWithoutSectionMatchesLegacyFormula() throws Exception {
    String canonicalLegacy =
        ATTEMPT_ID
            + "|"
            + CHALLENGE_ID
            + "|"
            + COHORT_ID
            + "|"
            + LEARNER_ID
            + "|"
            + MESSAGE
            + "|"
            + RISK_LEVEL
            + "|"
            + CONVERSATION_ID;

    MessageDigest digest = MessageDigest.getInstance("SHA-256");
    String expectedLegacyFingerprint =
        HexFormat.of().formatHex(digest.digest(canonicalLegacy.getBytes(StandardCharsets.UTF_8)));

    var req4Arg =
        new TutorInteractionService.Request(
            new TutorInteractionService.Request.Identity(
                ATTEMPT_ID, CHALLENGE_ID, COHORT_ID, LEARNER_ID),
            new TutorInteractionService.Request.Content(MESSAGE, CONVERSATION_ID, "es"),
            new TutorInteractionService.Request.Safety(RISK_LEVEL, null));

    var req5ArgNull =
        new TutorInteractionService.Request(
            new TutorInteractionService.Request.Identity(
                ATTEMPT_ID, CHALLENGE_ID, COHORT_ID, LEARNER_ID, null),
            new TutorInteractionService.Request.Content(MESSAGE, CONVERSATION_ID, "es"),
            new TutorInteractionService.Request.Safety(RISK_LEVEL, null));

    assertThat(req4Arg.fingerprint()).isEqualTo(expectedLegacyFingerprint);
    assertThat(req5ArgNull.fingerprint()).isEqualTo(expectedLegacyFingerprint);
  }

  @Test
  void fingerprintWithSectionDiffersFromWithoutSectionAndIsStable() throws Exception {
    var reqWithout =
        new TutorInteractionService.Request(
            new TutorInteractionService.Request.Identity(
                ATTEMPT_ID, CHALLENGE_ID, COHORT_ID, LEARNER_ID),
            new TutorInteractionService.Request.Content(MESSAGE, CONVERSATION_ID, "es"),
            new TutorInteractionService.Request.Safety(RISK_LEVEL, null));

    var reqWith =
        new TutorInteractionService.Request(
            new TutorInteractionService.Request.Identity(
                ATTEMPT_ID, CHALLENGE_ID, COHORT_ID, LEARNER_ID, SECTION_ID),
            new TutorInteractionService.Request.Content(MESSAGE, CONVERSATION_ID, "es"),
            new TutorInteractionService.Request.Safety(RISK_LEVEL, null));

    assertThat(reqWith.fingerprint()).isNotEqualTo(reqWithout.fingerprint());

    String firstCall = reqWith.fingerprint();
    String secondCall = reqWith.fingerprint();
    assertThat(firstCall).isEqualTo(secondCall);

    String canonicalWithSection =
        ATTEMPT_ID
            + "|"
            + CHALLENGE_ID
            + "|"
            + COHORT_ID
            + "|"
            + LEARNER_ID
            + "|"
            + MESSAGE
            + "|"
            + RISK_LEVEL
            + "|"
            + CONVERSATION_ID
            + "|"
            + SECTION_ID;
    String expectedWithSectionFingerprint =
        HexFormat.of().formatHex(
            MessageDigest.getInstance("SHA-256")
                .digest(canonicalWithSection.getBytes(StandardCharsets.UTF_8)));

    assertThat(reqWith.fingerprint()).isEqualTo(expectedWithSectionFingerprint);
  }

  @Test
  void materialLookupWithoutSectionCallsTwoArgumentContextFor() {
    TutorRagContextPort rag = mock(TutorRagContextPort.class);
    RagContext emptyContext =
        new RagContext(List.of(), List.of(), new SupportAssessment.InsufficientSupport(0, 1));
    when(rag.contextFor(any(), anyString())).thenReturn(emptyContext);

    TutorMaterialLookup lookup = new TutorMaterialLookup(rag, true, 1000L);
    AiCallAttribution attribution = new AiCallAttribution(AiCallDomain.TUTOR, COHORT_ID, LEARNER_ID);

    var pending = lookup.start(COHORT_ID, null, MESSAGE, attribution);
    var awaited = pending.await();

    assertThat(awaited).isNotNull();
    verify(rag).contextFor(COHORT_ID, MESSAGE);
    verify(rag, never()).contextFor(any(), any(), anyString());
  }

  @Test
  void materialLookupWithSectionCallsThreeArgumentContextFor() {
    TutorRagContextPort rag = mock(TutorRagContextPort.class);
    RagContext emptyContext =
        new RagContext(List.of(), List.of(), new SupportAssessment.InsufficientSupport(0, 1));
    when(rag.contextFor(any(), any(), anyString())).thenReturn(emptyContext);

    TutorMaterialLookup lookup = new TutorMaterialLookup(rag, true, 1000L);
    AiCallAttribution attribution = new AiCallAttribution(AiCallDomain.TUTOR, COHORT_ID, LEARNER_ID);

    var pending = lookup.start(COHORT_ID, SECTION_ID, MESSAGE, attribution);
    var awaited = pending.await();

    assertThat(awaited).isNotNull();
    verify(rag).contextFor(COHORT_ID, SECTION_ID, MESSAGE);
    verify(rag, never()).contextFor(COHORT_ID, MESSAGE);
  }
  @Test
  void materialLookupUsesResolvedSelectionInsteadOfResolvingSectionAgain() {
    TutorRagContextPort rag = mock(TutorRagContextPort.class);
    Set<UUID> selected = Set.of(UUID.randomUUID());
    when(rag.contextFor(COHORT_ID, MESSAGE, selected)).thenReturn(
        new RagContext(List.of(), List.of(), new SupportAssessment.InsufficientSupport(0, 1)));
    var lookup = new TutorMaterialLookup(rag, true, 1000L);
    var attribution = new AiCallAttribution(AiCallDomain.TUTOR, COHORT_ID, LEARNER_ID);
    lookup.start(COHORT_ID, SECTION_ID, MESSAGE, attribution, selected).await();
    verify(rag).contextFor(COHORT_ID, MESSAGE, selected);
    verify(rag, never()).contextFor(COHORT_ID, SECTION_ID, MESSAGE);
  }

}
