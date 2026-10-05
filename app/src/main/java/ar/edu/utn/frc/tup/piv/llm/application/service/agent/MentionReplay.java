package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentMentionLogPort;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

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

  /** @param quotaRegistryParam cuotas del agente, para el 429 repetido */
  MentionReplay(QuotaRegistry quotaRegistryParam) {
    this.quotaRegistry = quotaRegistryParam;
  }

  /** Vacía si hay que procesar de cero: id de otra cohorte o descarte previo.
   * @param recorded fila guardada para el {@code message_id}
   * @param request mención recibida
   * @return la respuesta de la primera vez, o vacía
   * @throws ResponseStatusException 400 o 429 si así terminó la primera vez */
  Optional<AgentMentionService.Response> responseFor(
      AgentMentionLogPort.Recorded recorded, AgentMentionService.Request request) {
    if (!Objects.equals(recorded.courseCohortId(), request.cohortUuid())) {
      LOG.warn("message_id '{}' ya registrado en otra cohorte: no se repite.", request.messageId());
      return Optional.empty();
    }
    var outcome =
        AgentMentionMetrics.Outcome.valueOf(recorded.outcome().toUpperCase(Locale.ROOT));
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
          throw new ResponseStatusException(HttpStatus.BAD_REQUEST, GUARDRAIL_MESSAGE);
      case QUOTA_EXCEEDED -> throw quotaRegistry.exceeded(QuotaRegistry.FUNCTION_AGENT);
      case DROPPED_ROLE, COURSE_DISABLED, LOOP_SUSPECTED -> Optional.empty();
    };
  }

  private static Optional<AgentMentionService.Response> response(
      String text, List<AgentMentionService.Citation> citations, String status) {
    return Optional.of(new AgentMentionService.Response(text, citations, status));
  }

  private static List<AgentMentionService.Citation> citations(
      AgentMentionLogPort.Recorded recorded) {
    return recorded.citations().stream()
        .map(c -> new AgentMentionService.Citation(c.documentName(), c.pageNumber(), c.excerpt()))
        .toList();
  }
}
