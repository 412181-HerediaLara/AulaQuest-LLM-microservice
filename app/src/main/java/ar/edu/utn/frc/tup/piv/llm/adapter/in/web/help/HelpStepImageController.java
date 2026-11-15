package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpStepImageQueryService;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpImageContent;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Entrega los bytes de las imágenes de paso de los manuales de ayuda. */
@RestController
@RequestMapping("${app.api.private-path}/v1/help/step-images")
public class HelpStepImageController {

  /** Vigencia de la caché privada, en segundos. */
  private static final long MAX_AGE_SECONDS = 86_400L;

  /** Servicio de lectura de imágenes. */
  private final HelpStepImageQueryService imageService;

  /** Resolvedor de audiencia por permisos. */
  private final HelpAudienceResolver audienceResolver;

  /** Contexto de organización de la petición. */
  private final OrganizationScopeContext organizationScope;

  /** Constructor con inyección de dependencias.
   * @param imageServiceParam servicio de lectura de imágenes
   * @param audienceResolverParam resolvedor de audiencia
   * @param organizationScopeParam contexto de organización
   */
  public HelpStepImageController(
      HelpStepImageQueryService imageServiceParam,
      HelpAudienceResolver audienceResolverParam,
      OrganizationScopeContext organizationScopeParam) {
    this.imageService = imageServiceParam;
    this.audienceResolver = audienceResolverParam;
    this.organizationScope = organizationScopeParam;
  }

  /** Devuelve el contenido de una imagen de paso.
   * @param imageId identificador de la imagen
   * @param ifNoneMatch validador de caché del cliente, si lo envía
   * @param httpRequest petición HTTP
   * @return 200 con los bytes, o 304 si el validador coincide
   */
  // Sin @RequirePermission: como el chat, autoriza HelpAudienceResolver.
  @GetMapping("/{imageId}/content")
  public ResponseEntity<byte[]> content(
      @PathVariable UUID imageId,
      @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch,
      HttpServletRequest httpRequest) {

    GatewayUserSupport.requireHumanAccount();
    HelpAudience audience = audienceResolver.resolveAudience();
    UUID organizationId = resolveOrganizationId(httpRequest);

    CacheControl cache = CacheControl.maxAge(MAX_AGE_SECONDS, TimeUnit.SECONDS).cachePrivate();
    // Con validador se consulta solo el hash: un 304 no lee los bytes.
    if (ifNoneMatch != null) {
      String current = quoted(imageService.sha256(imageId, audience, organizationId));
      if (matches(ifNoneMatch, current)) {
        return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(current).cacheControl(cache).build();
      }
    }
    HelpImageContent image = imageService.content(imageId, audience, organizationId);
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType(image.contentType()))
        .eTag(quoted(image.sha256()))
        .cacheControl(cache)
        .header("X-Content-Type-Options", "nosniff")
        .body(image.bytes());
  }

  private static String quoted(String sha256) {
    return "\"" + sha256 + "\"";
  }

  private static boolean matches(String header, String etag) {
    for (String candidate : header.split(",")) {
      String value = candidate.trim();
      if (value.startsWith("W/")) {
        value = value.substring(2);
      }
      if ("*".equals(value) || value.equals(etag)) {
        return true;
      }
    }
    return false;
  }

  private UUID resolveOrganizationId(HttpServletRequest request) {
    return organizationScope.assertedOrganization(request)
        .or(organizationScope::organizationId)
        .orElseThrow(OrganizationScopeUnavailableException::new);
  }
}
