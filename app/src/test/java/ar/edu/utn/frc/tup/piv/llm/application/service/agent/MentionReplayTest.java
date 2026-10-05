package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentMentionLogPort;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** #6686 — qué devuelve un reintento según el resultado ya registrado. */
class MentionReplayTest {

  private static final UUID COHORT = UUID.fromString("66860000-0000-4000-8000-000000000001");
  private final MentionReplay replay = new MentionReplay(new QuotaRegistry());

  private static AgentMentionService.Request request(UUID cohort) {
    return new AgentMentionService.Request(
        "msg-1", cohort.toString(), "th-1", "student", "al-1", "@agente pregunta");
  }

  private static AgentMentionLogPort.Recorded recorded(String outcome) {
    return new AgentMentionLogPort.Recorded(COHORT, outcome, null, List.of());
  }

  @Test
  void anAnsweredMentionRepeatsTheSameReplyAndCitations() {
    var stored =
        new AgentMentionLogPort.Recorded(
            COHORT,
            "answered",
            "Una pila es LIFO.",
            List.of(new AgentMentionLogPort.Citation("apunte.pdf", 3, "LIFO")));

    var response = replay.responseFor(stored, request(COHORT)).orElseThrow();

    assertThat(response.replyText()).isEqualTo("Una pila es LIFO.");
    assertThat(response.status()).isEqualTo(AgentMentionService.STATUS_OK);
    assertThat(response.citations())
        .containsExactly(new AgentMentionService.Citation("apunte.pdf", 3, "LIFO"));
  }

  @Test
  void anAbstentionRepeatsTheAbstention() {
    var response = replay.responseFor(recorded("abstained"), request(COHORT)).orElseThrow();

    assertThat(response.replyText()).isEqualTo(AgentMentionService.ABSTENTION_MESSAGE);
    assertThat(response.status()).isEqualTo(AgentMentionService.STATUS_BLOCKED_NO_SOURCE);
    assertThat(response.citations()).isEmpty();
  }

  @Test
  void moderationOutcomesRepeatTheirFixedMessage() {
    assertThat(replay.responseFor(recorded("moderation_blocked"), request(COHORT)).orElseThrow())
        .isEqualTo(
            new AgentMentionService.Response(
                AgentMentionService.MODERATION_BLOCKED_MESSAGE,
                List.of(),
                AgentMentionService.STATUS_BLOCKED));
    assertThat(replay.responseFor(recorded("moderation_held"), request(COHORT)).orElseThrow())
        .isEqualTo(
            new AgentMentionService.Response(
                AgentMentionService.MODERATION_HELD_MESSAGE,
                List.of(),
                AgentMentionService.STATUS_BLOCKED));
  }

  @Test
  void aGuardrailCutRepeatsThe400() {
    assertThatThrownBy(() -> replay.responseFor(recorded("guardrail_blocked"), request(COHORT)))
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST))
        .hasMessageContaining(MentionReplay.GUARDRAIL_MESSAGE);
  }

  @Test
  @DisplayName("Una mención cortada por cuota repite el 429 aunque ahora haya cuota")
  void aQuotaCutRepeatsThe429WithRetryAfter() {
    assertThatThrownBy(() -> replay.responseFor(recorded("quota_exceeded"), request(COHORT)))
        .isInstanceOfSatisfying(
            QuotaExceededException.class,
            e -> {
              assertThat(e.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
              assertThat(e.getFunctionKey()).isEqualTo(QuotaRegistry.FUNCTION_AGENT);
              assertThat(e.getRetryAfterSeconds()).isPositive();
            });
  }

  @ParameterizedTest
  @ValueSource(strings = {"dropped_role", "course_disabled", "loop_suspected"})
  @DisplayName("Un descarte previo al servicio no se repite: se procesa de cero")
  void discardsBeforeTheServiceAreNotReplayed(String outcome) {
    assertThat(replay.responseFor(recorded(outcome), request(COHORT))).isEmpty();
  }

  @Test
  @DisplayName("El mismo message_id desde otra cohorte nunca devuelve la respuesta ajena")
  void theSameMessageIdFromAnotherCohortIsNotReplayed() {
    var stored =
        new AgentMentionLogPort.Recorded(COHORT, "answered", "material ajeno", List.of());

    assertThat(replay.responseFor(stored, request(UUID.randomUUID()))).isEmpty();
  }
}
