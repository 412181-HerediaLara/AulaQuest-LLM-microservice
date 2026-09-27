package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.configuration.JwksRefreshJob;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Estado del job JWKS (rev 11). Verificacion: GET
 * ${app.api.private-path}/jwks-estado responde
 * {"resultado":"ok","keys":N,"kids":[...]}. */
@RestController
public class JwksEstadoController {

  /** Job que refresca periódicamente el JWKS usado para validar tokens. */
  private final JwksRefreshJob job;

  /** @param jobParam job de refresco de JWKS del que se lee el último estado. */
  public JwksEstadoController(JwksRefreshJob jobParam) {
    this.job = jobParam;
  }

  /** Reporta el último estado conocido del refresco de JWKS.
   * @return mapa con resultado, cantidad de claves, kids y fecha */
  @GetMapping("${app.api.private-path}/jwks-estado")
  @PreAuthorize("isAuthenticated()")
  public Map<String, Object> estado() {
    JwksRefreshJob.Estado e = job.estado();
    Map<String, Object> r = new LinkedHashMap<>();
    r.put("servicio", "llm-service");
    r.put("resultado", e.resultado());
    r.put("keys", e.cantidad());
    r.put("kids", e.kids());
    r.put("actualizadoEn", e.actualizadoEn());
    return r;
  }
}
