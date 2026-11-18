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
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PlatformGoldenSetPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService.GoldenSetSizeException;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService.InvalidReferenceScoresException;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseSummary;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Borrador y casos preparados para una plantilla de 1..N dimensiones. */
class PlatformGoldenSetServicePreparedTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final UUID ADMIN = UUID.randomUUID();
  private static final UUID VERSION = UUID.randomUUID();
  private static final UUID RUBRIC = UUID.randomUUID();
  private static final List<String> KEYS = List.of("autonomia", "claridad");

  private final PlatformGoldenSetPort goldenSets = mock(PlatformGoldenSetPort.class);
  private final AuditRecordPort audit = mock(AuditRecordPort.class);
  private final PlatformGoldenSetService service =
      new PlatformGoldenSetService(goldenSets, audit, mock(CalibrationExpirationService.class));
  private final CallerIdentity actor = CallerIdentity.ofUser(ADMIN, "req", null);

  private static JsonNode read(String json) {
    try {
      return JSON.readTree(json);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static GoldenSetCaseInput caseWith(String scores) {
    return new GoldenSetCaseInput(read("[{\"role\":\"student\",\"content\":\"hola\"}]"),
        read("{\"statement\":\"x\"}"), null, "ignorado", read(scores), null);
  }

  private void stubDraft() {
    when(goldenSets.createDraft("Casos", ADMIN))
        .thenReturn(Optional.of(new CourseGoldenSetVersion(VERSION, UUID.randomUUID(), 1, "DRAFT", null)));
  }

  @Test
  void aPreparedDraftIsPreparedForTheKeysOfItsTemplate() {
    stubDraft();
    when(goldenSets.prepareDraft(VERSION, RUBRIC, KEYS)).thenReturn(true);

    assertThat(service.createPreparedDraft("Casos", RUBRIC, KEYS, actor).id()).isEqualTo(VERSION);
    verify(goldenSets).prepareDraft(VERSION, RUBRIC, KEYS);
  }

  @Test
  void aDraftThatCannotBePreparedIs409() {
    stubDraft();
    when(goldenSets.prepareDraft(VERSION, RUBRIC, KEYS)).thenReturn(false);

    assertThatThrownBy(() -> service.createPreparedDraft("Casos", RUBRIC, KEYS, actor))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo("LLM_RESOURCE_NOT_DRAFT"));
  }

  @Test
  void aValidPreparedCaseIsSavedAndAudited() {
    when(goldenSets.countCases(VERSION)).thenReturn(2);
    when(goldenSets.addDraftCase(eq(VERSION), any()))
        .thenReturn(Optional.of(new GoldenSetCaseSummary(UUID.randomUUID(), 0, ADMIN.toString(), "DRAFT")));

    service.addPreparedCase(VERSION, KEYS, caseWith("{\"autonomia\":80,\"claridad\":70}"), actor);

    verify(goldenSets).addDraftCase(eq(VERSION), any());
    verify(audit).record(eq("golden_set.case_added"), eq("golden-set-case"), any(), eq(actor), anyString());
  }

  @Test
  void aPreparedCaseWithAnInvalidScoreOrAThirteenthCaseOrAPublishedVersionIsRejected() {
    when(goldenSets.countCases(VERSION)).thenReturn(2);
    assertThatThrownBy(() -> service.addPreparedCase(VERSION, KEYS, caseWith("{\"autonomia\":101,\"claridad\":70}"), actor))
        .isInstanceOf(InvalidReferenceScoresException.class);

    when(goldenSets.countCases(VERSION)).thenReturn(12);
    assertThatThrownBy(() -> service.addPreparedCase(VERSION, KEYS,
        caseWith("{\"autonomia\":80,\"claridad\":70}"), actor)).isInstanceOf(GoldenSetSizeException.class);

    when(goldenSets.countCases(VERSION)).thenReturn(2);
    when(goldenSets.addDraftCase(eq(VERSION), any())).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.addPreparedCase(VERSION, KEYS,
        caseWith("{\"autonomia\":80,\"claridad\":70}"), actor)).isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo("LLM_RESOURCE_NOT_DRAFT"));
    verify(audit, never()).record(eq("golden_set.case_added"), anyString(), any(), any(), anyString());
  }
}
