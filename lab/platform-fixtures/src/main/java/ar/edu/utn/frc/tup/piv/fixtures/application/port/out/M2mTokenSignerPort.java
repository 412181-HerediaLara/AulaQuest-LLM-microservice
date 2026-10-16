package ar.edu.utn.frc.tup.piv.fixtures.application.port.out;

import java.util.Map;

/** Firma de tokens M2M de laboratorio. El adaptador concreto define el algoritmo. */
public interface M2mTokenSignerPort {

  /**
   * @param claims claims del token (sub, aud, scope, token_use, iat, exp)
   * @return JWT compacto firmado
   */
  String sign(Map<String, Object> claims);
}
