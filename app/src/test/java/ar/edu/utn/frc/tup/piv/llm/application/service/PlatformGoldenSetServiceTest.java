package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PlatformGoldenSetPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService.GoldenSetSizeException;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService.InvalidReferenceScoresException;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Golden set institucional del admin (2026-10-24). */
class PlatformGoldenSetServiceTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final UUID ADMIN = UUID.randomUUID();
  private static final UUID VERSION = UUID.randomUUID();
  private static final String FIVE =
      "{\"AUTONOMY\":80,\"CLARITY\":70,\"PROGRESSION\":60,\"COMPLIANCE\":90,\"EFFICIENCY\":50}";

  private final PlatformGoldenSetPort goldenSets = mock(PlatformGoldenSetPort.class);
  private final AuditRecordPort audit = mock(AuditRecordPort.class);
  private final CalibrationExpirationService expirations = mock(CalibrationExpirationService.class);
  private final PlatformGoldenSetService service =
      new PlatformGoldenSetService(goldenSets, audit, expirations);
  private final CallerIdentity actor = CallerIdentity.ofUser(ADMIN, "req", null);

  private static GoldenSetCaseInput caseWith(String scores) {
    return new GoldenSetCaseInput(read("[{\"role\":\"student\",\"content\":\"hola\"}]"),
        read("{\"statement\":\"x\"}"), null, "ignorado", read(scores), null);
  }

  private static JsonNode read(String json) {
    try {
      return JSON.readTree(json);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static GoldenSetDetail detailWith(int cases) {
    return new GoldenSetDetail(VERSION, UUID.randomUUID(), "Institucional", 1, "DRAFT", null,
        IntStream.range(0, cases)
            .mapToObj(i -> new GoldenSetDetail.CaseItem(UUID.randomUUID(), i, read("[]"), read(FIVE)))
            .toList());
  }

  @BeforeEach
  void setUp() {
    when(goldenSets.addDraftCase(eq(VERSION), any()))
        .thenReturn(Optional.of(new GoldenSetCaseSummary(UUID.randomUUID(), 0, ADMIN.toString(), "DRAFT")));
    when(goldenSets.updateDraftCase(eq(VERSION), any(), any()))
        .thenReturn(Optional.of(new GoldenSetCaseSummary(UUID.randomUUID(), 0, ADMIN.toString(), "DRAFT")));
    when(goldenSets.findDetail(VERSION)).thenReturn(Optional.of(detailWith(3)));
    when(goldenSets.findVersion(VERSION))
        .thenReturn(Optional.of(new CourseGoldenSetVersion(VERSION, UUID.randomUUID(), 1, "DRAFT", null)));
    when(goldenSets.countCases(VERSION)).thenReturn(3);
  }

  @Test
  void aCaseScoresExactlyTheFiveInstitutionalDimensions_withTheAdminAsAuthor() {
    service.addCase(VERSION, caseWith(FIVE), actor);

    var saved = ArgumentCaptor.forClass(GoldenSetCaseInput.class);
    verify(goldenSets).addDraftCase(eq(VERSION), saved.capture());
    assertThat(saved.getValue().author()).isEqualTo(ADMIN.toString());
    verify(audit).record(eq("golden_set.case_added"), eq("golden-set-case"), any(), eq(actor), anyString());
  }

  @Test
  void aCaseWithAMissingOrExtraDimensionIsRejected() {
    assertThatThrownBy(() -> service.addCase(VERSION,
        caseWith("{\"AUTONOMY\":80,\"CLARITY\":70,\"PROGRESSION\":60,\"COMPLIANCE\":90}"), actor))
        .isInstanceOf(InvalidReferenceScoresException.class);
    assertThatThrownBy(() -> service.updateCase(VERSION, UUID.randomUUID(),
        caseWith("{\"AUTONOMY\":80,\"CLARITY\":70,\"PROGRESSION\":60,\"COMPLIANCE\":90,"
            + "\"EFFICIENCY\":50,\"OTRA\":1}"), actor))
        .isInstanceOf(InvalidReferenceScoresException.class);
    assertThatThrownBy(() -> service.addCase(VERSION, caseWith(FIVE.replace("80", "101")), actor))
        .isInstanceOf(InvalidReferenceScoresException.class);
    verify(goldenSets, never()).addDraftCase(any(), any());
  }

  @Test
  void aThirteenthCaseIsRejected_andAPublishedVersionCannotTakeCases() {
    when(goldenSets.countCases(VERSION)).thenReturn(12);
    assertThatThrownBy(() -> service.addCase(VERSION, caseWith(FIVE), actor))
        .isInstanceOf(GoldenSetSizeException.class);

    when(goldenSets.countCases(VERSION)).thenReturn(2);
    when(goldenSets.addDraftCase(eq(VERSION), any())).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.addCase(VERSION, caseWith(FIVE), actor))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo("LLM_RESOURCE_NOT_DRAFT"));
  }

  @Test
  void publishingNeedsThreeToTwelveCases_andNeverExpiresTheCalibrationInForce() {
    when(goldenSets.findDetail(VERSION)).thenReturn(Optional.of(detailWith(2)));
    assertThatThrownBy(() -> service.publish(VERSION, actor)).isInstanceOf(GoldenSetSizeException.class);
    when(goldenSets.findDetail(VERSION)).thenReturn(Optional.of(detailWith(13)));
    assertThatThrownBy(() -> service.publish(VERSION, actor)).isInstanceOf(GoldenSetSizeException.class)
        .hasMessage("Para publicar el Golden Set necesitás entre tres y doce casos");
    when(goldenSets.findDetail(VERSION)).thenReturn(Optional.of(detailWith(12)));
    when(goldenSets.publishDraft(VERSION)).thenReturn(true);
    service.publish(VERSION, actor);
    org.mockito.Mockito.clearInvocations(expirations, audit);

    var detail = detailWith(3);
    when(goldenSets.findDetail(VERSION)).thenReturn(Optional.of(detail));
    when(goldenSets.publishDraft(VERSION)).thenReturn(true);
    service.publish(VERSION, actor);

    verify(expirations, never()).expireByGoldenSet(any());
    verify(audit).record(eq("golden_set.published"), eq("golden-set-version"), eq(VERSION), eq(actor),
        anyString());
  }

  @Test
  void publishingAnswersRecalibrationRequiredWhenAVigentCalibrationUsesTheFamily() {
    var detail = detailWith(3);
    when(goldenSets.findDetail(VERSION)).thenReturn(Optional.of(detail));
    when(goldenSets.publishDraft(VERSION)).thenReturn(true);
    var required = new CalibrationExpirationService.RecalibrationNotice(true,
        CalibrationExpirationService.GOLDEN_SET_RECALIBRATION_MESSAGE);
    when(expirations.goldenSetPublished(detail.familyId())).thenReturn(required);

    assertThat(service.publish(VERSION, actor)).isEqualTo(required);
    verify(expirations, never()).expireByGoldenSet(any());
  }

  @Test
  void publishingAnswersNoRecalibrationWhenNothingVigentUsesTheFamilyOrThereIsNoExpirationService() {
    var detail = detailWith(3);
    when(goldenSets.findDetail(VERSION)).thenReturn(Optional.of(detail));
    when(goldenSets.publishDraft(VERSION)).thenReturn(true);
    when(expirations.goldenSetPublished(detail.familyId()))
        .thenReturn(new CalibrationExpirationService.RecalibrationNotice(false));
    assertThat(service.publish(VERSION, actor).required()).isFalse();

    var bare = new PlatformGoldenSetService(goldenSets);
    assertThat(bare.publish(VERSION, actor).required()).isFalse();
  }

  @Test
  void aNameIsRequired_andTheNextVersionNeedsAPublishedSource() {
    assertThatThrownBy(() -> service.createDraft(" ", actor)).isInstanceOf(CodedException.class);
    when(goldenSets.createDraft("Institucional 2026", ADMIN))
        .thenReturn(Optional.of(new CourseGoldenSetVersion(VERSION, UUID.randomUUID(), 1, "DRAFT", null)));
    assertThat(service.createDraft("  Institucional 2026 ", actor).id()).isEqualTo(VERSION);

    when(goldenSets.createNextDraft(VERSION, ADMIN)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.createNextVersion(VERSION, actor))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo("LLM_VERSION_SOURCE_NOT_PUBLISHED"));
  }

  // Sin índice único para PLATFORM, el nombre repetido se rechaza en la aplicación;
  // el largo se valida antes de llegar al VARCHAR(160).
  @Test
  void aRepeatedNameIs409_andATooLongNameIs422() {
    when(goldenSets.createDraft("Repetido", ADMIN)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.createDraft("Repetido", actor))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo("LLM_GOLDEN_SET_ALREADY_EXISTS"));

    assertThatThrownBy(() -> service.createDraft("x".repeat(161), actor))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo("VALIDATION_ERROR"));
    verify(goldenSets, never()).createDraft(eq("x".repeat(161)), any());
  }

  // Una versión que no existe (o es de un curso) es 404 también al tocar sus casos.
  @Test
  void touchingTheCasesOfAMissingVersionIs404() {
    UUID missing = UUID.randomUUID();
    when(goldenSets.findVersion(missing)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.addCase(missing, caseWith(FIVE), actor))
        .isInstanceOf(ResourceNotFoundException.class);
    assertThatThrownBy(() -> service.updateCase(missing, UUID.randomUUID(), caseWith(FIVE), actor))
        .isInstanceOf(ResourceNotFoundException.class);
    assertThatThrownBy(() -> service.deleteCase(missing, UUID.randomUUID(), actor))
        .isInstanceOf(ResourceNotFoundException.class);
    verify(goldenSets, never()).addDraftCase(eq(missing), any());
    verify(goldenSets, never()).deleteDraftCase(eq(missing), any());
  }

  @Test
  void deletingNeedsAnUnusedDraft_andAMissingVersionIs404() {
    when(goldenSets.softDeleteUnusedDraft(VERSION, ADMIN)).thenReturn(false);
    assertThatThrownBy(() -> service.deleteUnusedDraft(VERSION, actor))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo("LLM_RESOURCE_IN_USE"));
    when(goldenSets.deleteDraftCase(VERSION, VERSION)).thenReturn(false);
    assertThatThrownBy(() -> service.deleteCase(VERSION, VERSION, actor)).isInstanceOf(CodedException.class);

    UUID missing = UUID.randomUUID();
    when(goldenSets.findDetail(missing)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.get(missing)).isInstanceOf(ResourceNotFoundException.class);
    assertThat(service.list()).isEqualTo(List.of());
  }
}
