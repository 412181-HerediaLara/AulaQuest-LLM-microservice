package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.ByokModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.Mark;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.Origin;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.Policy;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ByokModelServiceTest {
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID ADMIN = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-11-16T12:00:00Z");
  private static final UUID GROQ = UUID.randomUUID();
  private static final UUID GEMINI = UUID.randomUUID();

  private final ByokModelPort port = mock(ByokModelPort.class);
  private final StudentKeySettingsService settings = StudentKeySettingsFixtures.allOn();
  private ByokModelService service;

  @BeforeEach
  void wire() {
    var organizations = mock(OrganizationScopeContext.class);
    when(organizations.requireOrganizationId()).thenReturn(ORG);
    var accepted = new Policy(RetentionClass.OWNER_VISIBLE_POSSIBLE, true, UUID.randomUUID(), NOW.minusSeconds(60),
        ByokModelPort.PROBE_CHAT_1_TOKEN);
    when(port.list(ORG)).thenReturn(List.of(
        new ByokModel(GROQ, "api-groq-com", "llama", "llama", false, true,
            new Origin("openai-compatible", "https://api.groq.com/openai/v1", "Groq"), accepted),
        new ByokModel(GEMINI, "gemini", "flash", "flash", false, false,
            new Origin("gemini", null, "Google Gemini"), Policy.defaults(RetentionClass.UNKNOWN))));
    service = new ByokModelService(port, new StudentKeyCatalog("", "byok-v1", port, false,
        StudentKeySettingsFixtures.allOn()), organizations, Clock.fixed(NOW, ZoneOffset.UTC), settings);
  }

  @Test
  void theListLeavesOutProvidersTheConfigurationDoesNotAdmit() {
    assertThat(service.list()).extracting(ByokModel::provider).containsExactly("api-groq-com");
  }

  @Test
  void aMarkThatOmitsRetentionAcceptanceAndProbeKeepsTheCurrentOnes() {
    service.replace(List.of(new Mark(GROQ, false, true, null, null, null)), ADMIN);

    ArgumentCaptor<List<Mark>> marks = ArgumentCaptor.forClass(List.class);
    verify(port).replace(eq(ORG), marks.capture(), eq(ADMIN), eq(NOW));
    assertThat(marks.getValue()).containsExactly(new Mark(GROQ, false, true, RetentionClass.OWNER_VISIBLE_POSSIBLE,
        true, ByokModelPort.PROBE_CHAT_1_TOKEN));
  }

  @Test
  void anExplicitMarkOverridesRetentionAcceptanceAndProbe() {
    service.replace(List.of(new Mark(GROQ, false, false, RetentionClass.NOT_VISIBLE_TO_OWNER, false,
        ByokModelPort.PROBE_MODELS)), ADMIN);

    ArgumentCaptor<List<Mark>> marks = ArgumentCaptor.forClass(List.class);
    verify(port).replace(eq(ORG), marks.capture(), eq(ADMIN), eq(NOW));
    assertThat(marks.getValue()).containsExactly(new Mark(GROQ, false, false, RetentionClass.NOT_VISIBLE_TO_OWNER,
        false, ByokModelPort.PROBE_MODELS));
  }

  @Test
  void aModelOfAProviderTheConfigurationDoesNotAdmitIsRejected() {
    assertThatThrownBy(() -> service.replace(List.of(new Mark(GEMINI, false, true, null, null, null)), ADMIN))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> service.replace(List.of(new Mark(UUID.randomUUID(), false, true, null, null, null)), ADMIN))
        .isInstanceOf(CodedException.class);
    verify(port, never()).replace(any(), any(), any(), any());
  }

  @Test
  void forcedNoStoreIsRejectedForOtherHosts() {
    assertThatThrownBy(() -> service.replace(List.of(new Mark(GROQ, false, false,
        RetentionClass.FORCED_NO_STORE, false, null)), ADMIN))
        .isInstanceOfSatisfying(CodedException.class, failure -> assertThat(failure.errors())
            .extracting(error -> error.get("field")).contains("retention_class"));
    verify(port, never()).replace(any(), any(), any(), any());
  }

  @Test
  void collidingAndReservedIdentifiersAreRejected() {
    UUID other = UUID.randomUUID();
    when(port.list(ORG)).thenReturn(List.of(
        model(GROQ, "api-foo-bar-com", "https://api.foo-bar.com/v1"),
        model(other, "api-foo-bar-com", "https://api.foo.bar.com/v1")));
    assertThatThrownBy(() -> service.replace(List.of(new Mark(GROQ, false, true, null, null, null),
        new Mark(other, false, true, null, null, null)), ADMIN)).isInstanceOf(CodedException.class);
    when(port.list(ORG)).thenReturn(List.of(model(other, "openai", "https://openai/v1")));
    assertThatThrownBy(() -> service.replace(List.of(new Mark(other, false, true, null, null, null)), ADMIN))
        .isInstanceOf(CodedException.class);
    verify(port, never()).replace(any(), any(), any(), any());
  }

  private static ByokModel model(UUID id, String provider, String url) {
    return new ByokModel(id, provider, "model", "model", false, true,
        new Origin("openai-compatible", url, provider), Policy.defaults(RetentionClass.UNKNOWN));
  }

  @Test
  void aRepeatedModelOrAnUnknownProbeModeIsRejected() {
    assertThatThrownBy(() -> service.replace(List.of(new Mark(GROQ, false, true, null, null, null), new Mark(GROQ, false, false, null, null, null)), ADMIN))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> service.replace(List.of(new Mark(GROQ, false, true, null, null, "PING")), ADMIN))
        .isInstanceOf(CodedException.class).hasMessageContaining("probe_mode");
    verify(port, never()).replace(any(), any(), any(), any());
  }

  @Test
  void lockedRejectsMarksAndCatalogChanges() {
    org.mockito.Mockito.doThrow(CodedException.withStatus(409, StudentKeySettingsService.LOCKED_CODE, "locked"))
        .when(settings).requireUnlocked(ORG);

    assertThatThrownBy(() -> service.replace(List.of(new Mark(GROQ, false, true, null, null, null)), ADMIN))
        .isInstanceOfSatisfying(CodedException.class,
            failure -> assertThat(failure.code()).isEqualTo(StudentKeySettingsService.LOCKED_CODE));
    assertThatThrownBy(() -> service.addCatalogModel("chatgpt-codex", "gpt-codex"))
        .isInstanceOfSatisfying(CodedException.class,
            failure -> assertThat(failure.code()).isEqualTo(StudentKeySettingsService.LOCKED_CODE));
    assertThatThrownBy(() -> service.removeCatalogModel(UUID.randomUUID()))
        .isInstanceOfSatisfying(CodedException.class,
            failure -> assertThat(failure.code()).isEqualTo(StudentKeySettingsService.LOCKED_CODE));
    verify(port, never()).replace(any(), any(), any(), any());
  }

  @Test
  void tutorMarkIsRejected() {
    assertThatThrownBy(() -> service.replace(List.of(new Mark(GROQ, true, true, null, null, null)), ADMIN))
        .isInstanceOfSatisfying(CodedException.class, failure -> {
          assertThat(failure.errors()).extracting(error -> error.get("code"))
              .contains(ByokModelService.TUTOR_NOT_ALLOWED);
          assertThat(failure.errors()).extracting(error -> error.get("field")).contains("models");
        });
    verify(port, never()).replace(any(), any(), any(), any());
  }

  @Test
  void aNewAcceptanceWithoutAnyFunctionIsRejectedBecauseItWouldBeLost() {
    UUID fresh = UUID.randomUUID();
    when(port.list(ORG)).thenReturn(List.of(model(fresh, "api-foo-bar-com", "https://api.foo-bar.com/v1")));

    assertThatThrownBy(() -> service.replace(List.of(new Mark(fresh, false, false, null, true, null)), ADMIN))
        .isInstanceOfSatisfying(CodedException.class, failure -> {
          assertThat(failure.httpStatus()).isEqualTo(422);
          assertThat(failure.errors()).extracting(error -> error.get("field")).contains("models");
          assertThat(failure.errors().get(0).get("params").toString()).contains(fresh.toString());
        });
    verify(port, never()).replace(any(), any(), any(), any());
  }

  @Test
  void turningOffAnAlreadyAcceptedModelOrAnUnacceptedOneStillGoesThrough() {
    UUID fresh = UUID.randomUUID();
    when(port.list(ORG)).thenReturn(List.of(model(fresh, "api-foo-bar-com", "https://api.foo-bar.com/v1"),
        new ByokModel(GROQ, "api-groq-com", "llama", "llama", false, true,
            new Origin("openai-compatible", "https://api.groq.com/openai/v1", "Groq"),
            new Policy(RetentionClass.OWNER_VISIBLE_POSSIBLE, true, UUID.randomUUID(), NOW, null))));

    service.replace(List.of(new Mark(GROQ, false, false, null, true, null),
        new Mark(fresh, false, false, null, false, null)), ADMIN);

    verify(port).replace(eq(ORG), any(), eq(ADMIN), eq(NOW));
  }

  @Test
  void acceptingTogetherWithTheCodeAgentIsAccepted() {
    UUID fresh = UUID.randomUUID();
    when(port.list(ORG)).thenReturn(List.of(model(fresh, "api-foo-bar-com", "https://api.foo-bar.com/v1")));

    service.replace(List.of(new Mark(fresh, false, true, null, true, null)), ADMIN);

    verify(port).replace(eq(ORG), any(), eq(ADMIN), eq(NOW));
  }

  @Test
  void modelIdsMayHaveSlashesBetweenSegments() {
    for (String ok : List.of("openai/gpt-oss-20b", "accounts/fireworks/models/llama-v3p1-8b-instruct", "gpt-4o")) {
      assertThat(ByokModelService.requireModelId(ok)).isEqualTo(ok);
    }
    for (String bad : List.of("/x", "a//b", "a/", "a b", "-a", "a".repeat(161))) {
      assertThatThrownBy(() -> ByokModelService.requireModelId(bad)).isInstanceOf(CodedException.class);
    }
  }
}
