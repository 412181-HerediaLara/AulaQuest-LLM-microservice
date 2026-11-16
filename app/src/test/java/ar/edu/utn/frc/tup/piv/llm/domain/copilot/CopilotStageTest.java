package ar.edu.utn.frc.tup.piv.llm.domain.copilot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class CopilotStageTest {

  @Test
  void theStageOrderMatchesTheDesignAndHasNineStages() {
    assertThat(CopilotStage.values()).containsExactly(
        CopilotStage.SCOPE, CopilotStage.FOCUS, CopilotStage.CRITERIA, CopilotStage.SKILLS,
        CopilotStage.CASES, CopilotStage.REHEARSAL, CopilotStage.SUMMARY, CopilotStage.DONE,
        CopilotStage.ABANDONED);
  }

  @Test
  void onlyDoneAndAbandonedAreTerminal() {
    Set<CopilotStage> terminal = EnumSet.noneOf(CopilotStage.class);
    for (CopilotStage stage : CopilotStage.values()) {
      if (stage.isTerminal()) {
        terminal.add(stage);
      }
    }
    assertThat(terminal).containsExactlyInAnyOrder(CopilotStage.DONE, CopilotStage.ABANDONED);
  }

  @ParameterizedTest
  @EnumSource(value = CopilotStage.class, names = {"SCOPE", "FOCUS", "CRITERIA", "SKILLS", "CASES", "REHEARSAL", "SUMMARY"})
  void workingStagesAreNotTerminal(CopilotStage stage) {
    assertThat(stage.isTerminal()).isFalse();
  }

  @Test
  void aSessionInATerminalStageIsNotActive() {
    assertThat(session(CopilotStage.DONE).isActive()).isFalse();
    assertThat(session(CopilotStage.ABANDONED).isActive()).isFalse();
    assertThat(session(CopilotStage.CASES).isActive()).isTrue();
  }

  @Test
  void aSessionIsExpiredOnlyAfterItsExpiryInstant() {
    Instant expiry = Instant.parse("2026-12-16T12:00:00Z");
    CopilotSession session = session(CopilotStage.FOCUS);
    assertThat(session.isExpired(expiry)).isFalse();
    assertThat(session.isExpired(expiry.plusSeconds(1))).isTrue();
  }

  @Test
  void aSessionRejectsNegativeRevisionAndNullStage() {
    assertThatThrownBy(() -> new CopilotSession(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null,
        UUID.randomUUID(), CopilotStage.SCOPE, JsonNodeFactory.instance.objectNode(),
        JsonNodeFactory.instance.objectNode(), -1, 0, Instant.EPOCH, Instant.EPOCH, Instant.EPOCH))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CopilotSession(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null,
        UUID.randomUUID(), null, JsonNodeFactory.instance.objectNode(),
        JsonNodeFactory.instance.objectNode(), 0, 0, Instant.EPOCH, Instant.EPOCH, Instant.EPOCH))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void onlyAMessageTurnConsumesTheModelLimit() {
    assertThat(CopilotTurnKind.MESSAGE.consumesMessageLimit()).isTrue();
    assertThat(CopilotTurnKind.MANUAL_EDIT.consumesMessageLimit()).isFalse();
    assertThat(CopilotTurnKind.GENERATE_CASES.consumesMessageLimit()).isFalse();
    assertThat(CopilotTurnKind.REHEARSE.consumesMessageLimit()).isFalse();
    assertThat(CopilotTurnKind.STAGE_CHANGE.consumesMessageLimit()).isFalse();
  }

  @Test
  void pendingAndRunningTurnsAreInFlight() {
    assertThat(CopilotTurnStatus.PENDING.isInFlight()).isTrue();
    assertThat(CopilotTurnStatus.RUNNING.isInFlight()).isTrue();
    assertThat(CopilotTurnStatus.SUCCEEDED.isInFlight()).isFalse();
    assertThat(CopilotTurnStatus.FAILED.isInFlight()).isFalse();
  }

  @Test
  void theLimitsOfSectionEightAreTheOnlyPlaceWhereTheyLive() {
    assertThat(CopilotPolicy.MAX_MESSAGE_TURNS_PER_SESSION).isEqualTo(40);
    assertThat(CopilotPolicy.MAX_MESSAGE_CHARS).isEqualTo(2000);
    assertThat(CopilotPolicy.SESSION_LIFETIME).isEqualTo(Duration.ofDays(30));
    assertThat(CopilotPolicy.messageLimitReached(39)).isFalse();
    assertThat(CopilotPolicy.messageLimitReached(40)).isTrue();
    Instant now = Instant.parse("2026-11-16T10:00:00Z");
    assertThat(CopilotPolicy.expiresAfter(now)).isEqualTo(Instant.parse("2026-12-16T10:00:00Z"));
  }

  private static CopilotSession session(CopilotStage stage) {
    Instant now = Instant.parse("2026-11-16T12:00:00Z");
    return new CopilotSession(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, UUID.randomUUID(),
        stage, JsonNodeFactory.instance.objectNode(), JsonNodeFactory.instance.objectNode(), 0, 0, now, now,
        CopilotPolicy.expiresAfter(now));
  }
}
