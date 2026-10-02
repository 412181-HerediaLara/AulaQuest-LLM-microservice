package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.CreateModerationAppealRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationAppealResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.mapper.ModerationAppealApiMapper;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.CreateModerationAppealCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationAppealUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationAppeal;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Controlador REST para el flujo de apelación de moderación por parte de los
 * alumnos (LLM-S12-H01). Expone POST y GET
 * ${app.api.private-path}/moderation/v1/appeals. */
@RestController
// EP-08 E-7: circuito humano de chat; solo con human-loop.enabled (INT-06).
@ConditionalOnProperty(name = "llm.moderation.human-loop.enabled", havingValue = "true")
@Deprecated(since = "EP-08")
public class ModerationAppealController {

  /** Caso de uso de apelaciones de moderación. */
  private final ModerationAppealUseCase useCase;

  /** @param useCaseParam caso de uso de apelaciones de moderación */
  public ModerationAppealController(ModerationAppealUseCase useCaseParam) {
    this.useCase = useCaseParam;
  }

  /** Crea una apelación para el usuario autenticado. No pensado para extensión.
   * @param request payload con el incidente y motivo de la apelación
   * @return 201 Created con la apelación creada */
  @PostMapping("${app.api.private-path:/api/llm}/moderation/v1/appeals")
  public ResponseEntity<ModerationAppealResponse> createAppeal(
      @Valid @RequestBody CreateModerationAppealRequest request) {

    String userId = resolveUserId();
    CreateModerationAppealCommand command = ModerationAppealApiMapper.toCommand(request, userId);
    ModerationAppeal created = useCase.createAppeal(command);

    return ResponseEntity.status(HttpStatus.CREATED)
        .body(ModerationAppealApiMapper.toResponse(created));
  }

  /** Consulta una apelación validando que pertenezca al usuario autenticado. No
   * pensado para extensión.
   * @param appealId id de la apelación a consultar
   * @return 200 OK con la apelación, si el usuario es su dueño */
  @GetMapping("${app.api.private-path:/api/llm}/moderation/v1/appeals/{appealId}")
  public ResponseEntity<ModerationAppealResponse> getAppeal(@PathVariable UUID appealId) {

    String userId = resolveUserId();
    ModerationAppeal appeal = useCase.getAppeal(appealId, userId);

    return ResponseEntity.ok(ModerationAppealApiMapper.toResponse(appeal));
  }

  private String resolveUserId() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth != null
        && auth.isAuthenticated()
        && auth.getName() != null
        && !"anonymousUser".equalsIgnoreCase(auth.getName())) {
      return auth.getName().trim();
    }

    throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Usuario no autenticado");
  }
}
