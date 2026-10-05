package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.configuration.JwksRefreshJob;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Estado del job JWKS (rev 11). Verificacion: GET
 * ${app.api.private-path}/jwks-status responde
 * {"result":"ok","keys":N,"kids":[...]}. */
@RestController
public class JwksStatusController {

  /** Job que refresca periódicamente el JWKS usado para validar tokens. */
  private final JwksRefreshJob job;

  /** @param jobParam job de refresco de JWKS del que se lee el último estado. */
  public JwksStatusController(JwksRefreshJob jobParam) {
    this.job = jobParam;
  }

  /** Reporta el último estado conocido del refresco de JWKS.
   * @return mapa con result, cantidad de claves, kids y fecha */
  @GetMapping("${app.api.private-path}/jwks-status")
  @PreAuthorize("isAuthenticated()")
  public Map<String, Object> status() {
    JwksRefreshJob.Estado e = job.estado();
    Map<String, Object> r = new LinkedHashMap<>();
    r.put("service", "llm-service");
    r.put("result", e.resultado());
    r.put("keys", e.cantidad());
    r.put("kids", e.kids());
    r.put("updated_at", e.actualizadoEn());
    return r;
  }
}
