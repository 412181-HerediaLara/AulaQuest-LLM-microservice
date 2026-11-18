package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.DeviceAuthorizationRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.DevicePollRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.DevicePollResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.DeviceStartResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.KeyItem;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ChatGptCodexLoginService;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ChatGptCodexLoginService.Consent;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ChatGptCodexLoginService.PollResult;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ChatGptCodexLoginService.StartResult;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Conecta la cuenta de ChatGPT del alumno con el login por dispositivo. Cada
 * alumno conecta solo la suya y nunca recibe un token en la respuesta. */
@RestController
@RequestMapping("${app.api.private-path}/me/assistant-key/chatgpt-codex/device-authorization")
public class ChatGptCodexLoginController {
  /** Permiso de la ruta, el mismo de la key del alumno. */
  private static final String PERMISSION = "llm.assistant-key.manage";
  /** Campo del cuerpo con el handle sellado. */
  private static final String LOGIN_HANDLE = "login_handle";

  /** Caso de uso del login por dispositivo. */
  private final ChatGptCodexLoginService service;

  /** @param serviceParam caso de uso del login por dispositivo */
  public ChatGptCodexLoginController(ChatGptCodexLoginService serviceParam) {
    this.service = serviceParam;
  }

  private static UUID me() {
    return GatewayUserSupport.requireHumanAccount().delegatedUserId();
  }

  /** @param request consentimiento aceptado
   * @return el código y el handle sellado del login */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = PERMISSION, legacyRoles = {STUDENT_ROLE})
  @PostMapping
  public DeviceStartResponse start(@RequestBody DeviceAuthorizationRequest request) {
    request.rejectUnknownFields();
    StartResult result = service.start(me(), new Consent(request.consent(), request.accepted()));
    return new DeviceStartResponse(result.loginHandle(), result.userCode(), result.verificationUri(),
        result.intervalSeconds(), result.expiresAt());
  }

  /** @param request handle sellado del login
   * @return {@code PENDING} o {@code CONNECTED} con la key guardada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = PERMISSION, legacyRoles = {STUDENT_ROLE})
  @PostMapping("/poll")
  public DevicePollResponse poll(@RequestBody DevicePollRequest request) {
    request.rejectUnknownFields();
    String handle = request.handle();
    if (handle == null || handle.isBlank()) {
      throw CatalogCodes.unprocessable("Falta el handle del login.", LOGIN_HANDLE,
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    PollResult result = service.poll(me(), handle);
    return ChatGptCodexLoginService.CONNECTED.equals(result.status())
        ? DevicePollResponse.connected(KeyItem.from(result.key()))
        : DevicePollResponse.pending();
  }
}
