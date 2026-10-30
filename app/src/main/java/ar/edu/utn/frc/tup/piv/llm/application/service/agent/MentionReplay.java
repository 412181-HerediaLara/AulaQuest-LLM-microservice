package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentMentionLogPort;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Rearma la respuesta de una mención ya registrada (#6686), para que un
 * reintento con el mismo {@code message_id} reciba lo mismo sin volver a
 * consultar el RAG, descontar cuota ni invocar el modelo. */
final class MentionReplay {

  /** Detalle del 400 repetido: el motivo original del guardarraíl no se
   * guarda. */
  static final String GUARDRAIL_MESSAGE =
      "La mención fue bloqueada por los controles de entrada.";

  /** Logger de las repeticiones y de los ids reutilizados entre cohortes. */
  private static final Logger LOG = LoggerFactory.getLogger(MentionReplay.class);

  /** Arma el mismo 429 que la cuota agotada, con su Retry-After. */
  private final QuotaRegistry quotaRegistry;
  /** Reloj para saber si un 429 guardado es del día UTC en curso. */
  private final Clock clock;

  /** @param quotaRegistryParam cuotas del agente, para el 429 repetido
   * @param clockParam reloj; la cuota se renueva a medianoche UTC */
  MentionReplay(QuotaRegistry quotaRegistryParam, Clock clockParam) {
    this.quotaRegistry = quotaRegistryParam;
    this.clock = clockParam;
  }

  /** Vacía si hay que procesar de cero: otra cohorte, descarte previo, 429
   * de otro día o un resultado que este código no conoce.
   * @param recorded fila guardada para el {@code message_id}
   * @param request mención recibida
   * @return la respuesta de la primera vez, o vacía
   * @throws CodedException 400 o 429 si así terminó la primera vez */
  Optional<AgentMentionService.Response> responseFor(
      AgentMentionLogPort.Recorded recorded, AgentMentionService.Request request) {
    if (!Objects.equals(recorded.courseCohortId(), request.cohortUuid())) {
      LOG.warn("message_id '{}' ya registrado en otra cohorte: no se repite.", request.messageId());
      return Optional.empty();
    }
    Optional<AgentMentionMetrics.Outcome> known = outcomeOf(recorded);
    if (known.isEmpty()) {
      LOG.warn("Mención '{}' con resultado desconocido: se procesa.", request.messageId());
      return Optional.empty();
    }
    var outcome = known.get();
    LOG.info("Mención '{}' ya procesada ({}): se repite.", request.messageId(), outcome);
    return switch (outcome) {
      case ANSWERED ->
          response(recorded.replyText(), citations(recorded), AgentMentionService.STATUS_OK);
      case ABSTAINED ->
          response(
              AgentMentionService.ABSTENTION_MESSAGE,
              List.of(),
              AgentMentionService.STATUS_BLOCKED_NO_SOURCE);
      case MODERATION_BLOCKED ->
          response(
              AgentMentionService.MODERATION_BLOCKED_MESSAGE,
              List.of(),
              AgentMentionService.STATUS_BLOCKED);
      case MODERATION_HELD ->
          response(
              AgentMentionService.MODERATION_HELD_MESSAGE,
              List.of(),
              AgentMentionService.STATUS_BLOCKED);
      case GUARDRAIL_BLOCKED ->
          throw new CodedException(CatalogCodes.LLM_AGENT_GUARDRAIL_BLOCKED, GUARDRAIL_MESSAGE);
      case QUOTA_EXCEEDED -> quotaCut(recorded);
      case DROPPED_ROLE, COURSE_DISABLED, LOOP_SUSPECTED, AI_DISABLED, FAILED -> Optional.empty();
    };
  }

  /** El 429 se repite solo el mismo día UTC (después la cuota se renovó).
   * @param recorded fila con {@code quota_exceeded}
   * @return vacía si la fila es de un día anterior
   * @throws QuotaExceededException si es del día en curso */
  private Optional<AgentMentionService.Response> quotaCut(AgentMentionLogPort.Recorded recorded) {
    LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
    if (recorded.recordedAt() != null
        && recorded.recordedAt().atZoneSameInstant(ZoneOffset.UTC).toLocalDate().isBefore(today)) {
      return Optional.empty();
    }
    throw quotaRegistry.exceeded(QuotaRegistry.FUNCTION_AGENT);
  }

  private static Optional<AgentMentionMetrics.Outcome> outcomeOf(
      AgentMentionLogPort.Recorded recorded) {
    return Arrays.stream(AgentMentionMetrics.Outcome.values())
        .filter(outcome -> outcome.tag().equals(recorded.outcome()))
        .findFirst();
  }

  private static Optional<AgentMentionService.Response> response(
      String text, List<AgentMentionService.Citation> citations, String status) {
    return Optional.of(new AgentMentionService.Response(text, citations, status));
  }

  private static List<AgentMentionService.Citation> citations(
      AgentMentionLogPort.Recorded recorded) {
    return recorded.citations().stream()
        .map(c -> new AgentMentionService.Citation(
            c.documentId(), c.documentName(), c.pageNumber(), c.chunkIndex(), c.excerpt(),
            c.pageType(), c.similarity()))
        .toList();
  }
}
