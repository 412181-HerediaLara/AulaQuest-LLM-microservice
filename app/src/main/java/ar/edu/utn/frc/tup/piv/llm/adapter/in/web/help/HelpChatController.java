package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpChatCaller;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpChatResult;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpChatService;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Controlador de chat de ayuda. */
@RestController
@RequestMapping("${app.api.private-path}/v1/help/chat")
public class HelpChatController {

  /** Servicio de conversación de ayuda. */
  private final HelpChatService chatService;

  /** Resolvedor de audiencia por permisos. */
  private final HelpAudienceResolver audienceResolver;

  /** Contexto de organización de la petición. */
  private final OrganizationScopeContext organizationScope;

  /** Constructor con inyección de dependencias.
   * @param chatServiceParam servicio de conversación
   * @param audienceResolverParam resolvedor de audiencia
   * @param organizationScopeParam contexto de organización
   */
  public HelpChatController(
      HelpChatService chatServiceParam,
      HelpAudienceResolver audienceResolverParam,
      OrganizationScopeContext organizationScopeParam) {
    this.chatService = chatServiceParam;
    this.audienceResolver = audienceResolverParam;
    this.organizationScope = organizationScopeParam;
  }

  /** Atiende un turno de chat.
   * @param request payload con el mensaje y sessionId opcional
   * @param httpRequest petición HTTP para extraer headers de Gateway
   * @return respuesta con sessionId y texto
   */
  // Sin @RequirePermission: admite un solo código y hay uno por audiencia.
  // HelpAudienceResolver exige cualquiera de los cuatro (403 si no tiene).
  @PostMapping
  public ResponseEntity<HelpChatResponse> chat(
      @Valid @RequestBody HelpChatRequest request,
      HttpServletRequest httpRequest) {

    GatewayUserSupport.requireHumanAccount();
    // Primero la autorización: sin permiso, 403 antes que el error de organización.
    HelpAudience audience = audienceResolver.resolveAudience();
    UUID organizationId = resolveOrganizationId(httpRequest);
    UUID userId = HumanPrincipalSupport.requireUser().delegatedUserId();

    HelpChatResult result = chatService.chat(
        request.sessionId(), request.message(),
        new HelpChatCaller(organizationId, userId, audience));

    return ResponseEntity.ok(new HelpChatResponse(
        result.sessionId(), result.reply(), HelpChatGuideResponse.fromDomain(result.guide())));
  }

  /** Cierra y elimina la sesión de chat especificada.
   * @param sessionId identificador de la sesión
   * @param httpRequest petición HTTP
   * @return respuesta 204 No Content
   */
  // Misma autorización que el chat: la resuelve HelpAudienceResolver.
  @DeleteMapping("/{sessionId}")
  public ResponseEntity<Void> closeSession(
      @PathVariable UUID sessionId,
      HttpServletRequest httpRequest) {

    GatewayUserSupport.requireHumanAccount();
    audienceResolver.resolveAudience();
    UUID organizationId = resolveOrganizationId(httpRequest);
    UUID userId = HumanPrincipalSupport.requireUser().delegatedUserId();

    chatService.closeSession(sessionId, organizationId, userId);

    return ResponseEntity.noContent().build();
  }

  private UUID resolveOrganizationId(HttpServletRequest request) {
    return organizationScope.assertedOrganization(request)
        .or(organizationScope::organizationId)
        .orElseThrow(OrganizationScopeUnavailableException::new);
  }
}
