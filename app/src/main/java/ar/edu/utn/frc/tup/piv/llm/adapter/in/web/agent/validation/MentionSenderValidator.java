package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.validation;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.AgentMentionRequest;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.MentionAdmissionPolicy;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/** Valida el rol del remitente de una mención al agente (LLM-S18-H02 / T1):
 * solo "student" y "teacher" siguen; el resto se descarta en silencio con
 * HTTP 204. La regla vive en {@link MentionAdmissionPolicy}, compartida con el
 * consumidor de eventos. */
@Component
public class MentionSenderValidator {
  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(MentionSenderValidator.class);

  /** Roles autorizados, tomados de la política compartida. */
  private final Set<String> allowedRoles;

  /** Crea el validador con los roles de la política compartida. */
  public MentionSenderValidator() {
    this.allowedRoles = MentionAdmissionPolicy.allowedRoles();
  }

  /** Evalúa si el rol del remitente está autorizado a interactuar.
   * @param senderRole rol enviado por chat-service ("student"/"teacher"/etc.)
   * @return true si es student o teacher, false en caso contrario */
  public boolean isAuthorized(String senderRole) {
    return allowedRoles.contains(MentionAdmissionPolicy.normalizedRole(senderRole));
  }

  /** Alias compatible con interfaces de validación de remitente.
   * @param senderRole rol enviado por chat-service.
   * @return true si es student o teacher, false en caso contrario. */
  public boolean isValidSender(String senderRole) {
    return isAuthorized(senderRole);
  }

  /** Evalúa si una solicitud debe ser descartada silenciosamente.
   * @param senderRole rol enviado
   * @return true si debe descartarse (bot, system, nulo, vacío, desconocido) */
  public boolean shouldDrop(String senderRole) {
    return !isAuthorized(senderRole);
  }

  /** Retorna la respuesta canónica de descarte silencioso: HTTP 204 No Content.
   * @return respuesta vacía con estado 204. */
  public ResponseEntity<Void> silentDropResponse() {
    return ResponseEntity.noContent().build();
  }

  /** Valida el rol del remitente. Si no está autorizado, retorna un Optional
   * HTTP 204 No Content. Si está autorizado, retorna un Optional vacío para
   * permitir continuar la ejecución.
   * @param senderRole rol recibido
   * @return Optional con 204 No Content si se debe descartar */
  public Optional<ResponseEntity<Void>> validate(String senderRole) {
    if (!isAuthorized(senderRole)) {
      // Drop silencioso: no se registra como error ni advertencia de fallo (CA2, CA5)
      LOG.debug("Silent drop de mención por sender_role: '{}'",
          MentionAdmissionPolicy.normalizedRole(senderRole));
      return Optional.of(silentDropResponse());
    }
    return Optional.empty();
  }

  /** Valida una solicitud completa de mención al agente.
   * @param request payload de la mención
   * @return Optional con 204 No Content si se debe descartar */
  public Optional<ResponseEntity<Void>> validate(AgentMentionRequest request) {
    if (request == null) {
      return Optional.of(silentDropResponse());
    }
    return validate(request.senderRole());
  }
}
