package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationDecisionRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationDecisionResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.mapper.ModerationApiMapper;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Controlador REST para el endpoint de decisión de moderación síncrono
 * (LLM-S11-H01). Responde en POST /moderation/v1/decisions y
 * ${app.api.private-path}/moderation/v1/decisions. */
@RestController
public class ModerationDecisionController {

  /** Validador de scope M2M requerido para invocar este controlador. */
  private final ModerationGatewayAuthorization authorization;
  /** Caso de uso de decisión de moderación. */
  private final ModerationDecisionUseCase useCase;

  /** @param authorizationParam validador de scope M2M
   * @param useCaseParam caso de uso de decisión de moderación */
  public ModerationDecisionController(
      ModerationGatewayAuthorization authorizationParam, ModerationDecisionUseCase useCaseParam) {
    this.authorization = authorizationParam;
    this.useCase = useCaseParam;
  }

  /** Evalúa un mensaje y devuelve la decisión de moderación. No pensado para
   * extensión.
   * @param request payload con el mensaje a evaluar
   * @param headers headers HTTP de la solicitud, validados contra el scope
   * @return 200 OK con la decisión de moderación */
  @PostMapping({
    "/moderation/v1/decisions",
    "${app.api.private-path:/api/llm}/moderation/v1/decisions"
  })
  public ResponseEntity<ModerationDecisionResponse> decide(
      @Valid @RequestBody ModerationDecisionRequest request,
      @RequestHeader(required = false) MultiValueMap<String, String> headers) {
    // Valida token técnico/Gateway con scope 'moderation:decide'
    authorization.requireScope(headers);

    ModerationDecisionCommand command = ModerationApiMapper.toCommand(request);
    ModerationDecision decision = useCase.decide(command);

    return ResponseEntity.ok(ModerationApiMapper.toResponse(decision));
  }

  /** Retira una decisión previamente emitida; 409 si es ALLOW o no tuvo
   * revisión docente explícita (CA_negativo_1 / LLM-S11-H01).
   * @param messageId id del mensaje cuya decisión se retira
   * @param headers headers HTTP de la solicitud, validados contra el scope
   * @param requestedBy id o rol de quien solicita el retiro
   * @return 204 No Content si el retiro fue autorizado */
  @DeleteMapping({
    "/moderation/v1/decisions/{messageId}",
    "${app.api.private-path:/api/llm}/moderation/v1/decisions/{messageId}"
  })
  public ResponseEntity<Void> retire(
      @PathVariable String messageId,
      @RequestHeader(required = false) MultiValueMap<String, String> headers,
      @RequestHeader(value = "X-User-Id", required = false) String requestedBy) {
    authorization.requireScope(headers);

    useCase.retireDecision(messageId, requestedBy);

    return ResponseEntity.noContent().build();
  }
}
