package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationDecisionRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationDecisionResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.mapper.ModerationApiMapper;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.LogSafe;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationCandidateDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Controlador REST para el endpoint de decisión de moderación síncrono
 * (LLM-S11-H01, EP-08). Responde en POST
 * ${app.api.private-path}/moderation/v1/decisions (contrato 1.2.0; H01-06:
 * solo bajo el prefijo del Gateway). */
@RestController
public class ModerationDecisionController {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ModerationDecisionController.class);

  /** Validador de scope M2M requerido para invocar este controlador. */
  private final ModerationGatewayAuthorization authorization;
  /** Caso de uso del candidato (EP-08): candidato + contexto a veredicto. */
  private final ModerationCandidateDecisionUseCase candidateUseCase;
  /** Caso de uso legado, solo para retirar decisiones. */
  private final ModerationDecisionUseCase legacyUseCase;

  /** @param authorizationParam validador de scope M2M
   * @param candidateUseCaseParam caso de uso del candidato
   * @param legacyUseCaseParam caso de uso legado de retiro de decisiones */
  public ModerationDecisionController(
      ModerationGatewayAuthorization authorizationParam,
      ModerationCandidateDecisionUseCase candidateUseCaseParam,
      ModerationDecisionUseCase legacyUseCaseParam) {
    this.authorization = authorizationParam;
    this.candidateUseCase = candidateUseCaseParam;
    this.legacyUseCase = legacyUseCaseParam;
  }

  /** Decide un candidato con su contexto. No pensado para extensión.
   * @param request candidato, contexto y clave de idempotencia
   * @return 200 OK con decisión, severidad, id, proveedor y latencia */
  @PostMapping("${app.api.private-path:/api/llm}/moderation/v1/decisions")
  public ResponseEntity<ModerationDecisionResponse> decide(
      @Valid @RequestBody ModerationDecisionRequest request) {
    // Valida token técnico/Gateway con scope 'moderation:decide'
    authorization.requireScope();

    if (request.clientSeverity() != null) {
      // La severidad la asigna solo el clasificador (CA7); no se loguea el valor para no
      // reflejar input del cliente.
      LOG.warn(
          "Severidad enviada por el cliente descartada para idempotency_key='{}'",
          LogSafe.value(request.idempotencyKey()));
    }

    ModerationDecisionCommand command = ModerationApiMapper.toCommand(request);
    ModerationDecision decision = candidateUseCase.decideCandidate(command);

    return ResponseEntity.ok(ModerationApiMapper.toResponse(decision));
  }

  /** Retira una decisión previamente emitida; 409 si es ALLOW o no tuvo
   * revisión docente explícita (CA_negativo_1 / LLM-S11-H01). No pensado para
   * extensión.
   * @param messageId id del mensaje cuya decisión se retira
   * @param requestedBy id o rol de quien solicita el retiro
   * @return 204 No Content si el retiro fue autorizado */
  @DeleteMapping("${app.api.private-path:/api/llm}/moderation/v1/decisions/{messageId}")
  public ResponseEntity<Void> retire(
      @PathVariable String messageId,
      @RequestHeader(value = "X-User-Id", required = false) String requestedBy) {
    authorization.requireScope();

    legacyUseCase.retireDecision(messageId, requestedBy);

    return ResponseEntity.noContent().build();
  }
}
