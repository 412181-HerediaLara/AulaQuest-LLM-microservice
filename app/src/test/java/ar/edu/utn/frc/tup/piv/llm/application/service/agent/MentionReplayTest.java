package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentMentionLogPort;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

/** #6686 — qué devuelve un reintento según el resultado ya registrado. */
class MentionReplayTest {

  private static final UUID COHORT = UUID.fromString("66860000-0000-4000-8000-000000000001");
  /** 2026-10-05 15:00 UTC. */
  private static final Instant NOW = Instant.parse("2026-10-05T15:00:00Z");
  private static final OffsetDateTime TODAY = OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC);
  private final MentionReplay replay =
      new MentionReplay(new QuotaRegistry(), Clock.fixed(NOW, ZoneOffset.UTC));

  private static AgentMentionService.Request request(UUID cohort) {
    return new AgentMentionService.Request(
        "msg-1", cohort.toString(), "th-1", "student", "al-1", "@agente pregunta");
  }

  private static AgentMentionLogPort.Recorded recorded(String outcome) {
    return new AgentMentionLogPort.Recorded(COHORT, outcome, null, List.of(), TODAY);
  }

  @Test
  void anAnsweredMentionRepeatsTheSameReplyAndCitations() {
    var stored =
        new AgentMentionLogPort.Recorded(
            COHORT,
            "answered",
            "Una pila es LIFO.",
            List.of(new AgentMentionLogPort.Citation(
                null, "apunte.pdf", 3, 0, "LIFO", "TEXT", 0.91)),
            TODAY);

    var response = replay.responseFor(stored, request(COHORT)).orElseThrow();

    assertThat(response.replyText()).isEqualTo("Una pila es LIFO.");
    assertThat(response.status()).isEqualTo(AgentMentionService.STATUS_OK);
    assertThat(response.citations())
        .containsExactly(
            new AgentMentionService.Citation(null, "apunte.pdf", 3, 0, "LIFO", "TEXT", 0.91));
  }

  @Test
  @DisplayName("Una cita persistida antes de enriquecer el registro se repite con los campos nuevos en null")
  void aLegacyCitationIsReplayedWithNullEnrichment() {
    var stored =
        new AgentMentionLogPort.Recorded(
            COHORT,
            "answered",
            "Una pila es LIFO.",
            List.of(new AgentMentionLogPort.Citation("apunte.pdf", 3, "LIFO")),
            TODAY);

    var response = replay.responseFor(stored, request(COHORT)).orElseThrow();

    assertThat(response.citations()).singleElement()
        .satisfies(citation -> {
          assertThat(citation.pageType()).isNull();
          assertThat(citation.similarity()).isNull();
        });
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
            CodedException.class,
            e -> {
              assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.BAD_REQUEST);
              assertThat(e.code()).isEqualTo("LLM_AGENT_GUARDRAIL_BLOCKED");
            })
        .hasMessageContaining(MentionReplay.GUARDRAIL_MESSAGE);
  }

  @Test
  @DisplayName("Una mención cortada por cuota hoy repite el 429 aunque ahora haya cuota")
  void aQuotaCutRepeatsThe429WithRetryAfter() {
    assertThatThrownBy(() -> replay.responseFor(recorded("quota_exceeded"), request(COHORT)))
        .isInstanceOfSatisfying(
            QuotaExceededException.class,
            e -> {
              assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
              assertThat(e.getFunctionKey()).isEqualTo(QuotaRegistry.FUNCTION_AGENT);
              assertThat(e.getRetryAfterSeconds()).isPositive();
              assertThat(e.code()).isEqualTo("LLM_QUOTA_EXCEEDED");
              assertThat(e.params())
                  .containsEntry("function", QuotaRegistry.FUNCTION_AGENT)
                  .containsKey("retryAfterSeconds");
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
        new AgentMentionLogPort.Recorded(COHORT, "answered", "material ajeno", List.of(), TODAY);

    assertThat(replay.responseFor(stored, request(UUID.randomUUID()))).isEmpty();
  }

  @Test
  @DisplayName("Un 429 de un día UTC anterior no se repite: la cuota ya se renovó")
  void aQuotaCutFromAPreviousUtcDayIsProcessedAgain() {
    var yesterday =
        new AgentMentionLogPort.Recorded(
            COHORT, "quota_exceeded", null, List.of(), TODAY.minusDays(1));

    assertThat(replay.responseFor(yesterday, request(COHORT))).isEmpty();
  }

  @Test
  @DisplayName("Un 429 de un minuto antes de la medianoche UTC sigue siendo de otro día")
  void theUtcDayBoundaryIsRespected() {
    var lateYesterday =
        new AgentMentionLogPort.Recorded(
            COHORT,
            "quota_exceeded",
            null,
            List.of(),
            OffsetDateTime.parse("2026-10-04T23:59:00Z").withOffsetSameInstant(ZoneOffset.ofHours(-3)));

    assertThat(replay.responseFor(lateYesterday, request(COHORT))).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"processing", "algo-nuevo", "ANSWERED"})
  @DisplayName("Un resultado que el código no conoce se procesa de cero en vez de dar 500")
  void anUnknownOutcomeIsProcessedAgain(String outcome) {
    assertThat(replay.responseFor(recorded(outcome), request(COHORT))).isEmpty();
  }

  @Test
  void aNullOutcomeIsProcessedAgain() {
    assertThat(replay.responseFor(recorded(null), request(COHORT))).isEmpty();
  }
}
