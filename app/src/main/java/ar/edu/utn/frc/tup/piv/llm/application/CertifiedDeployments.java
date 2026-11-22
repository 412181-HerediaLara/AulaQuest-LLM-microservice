package ar.edu.utn.frc.tup.piv.llm.application;

import java.util.UUID;

/** Los despliegues con que una calibración certificó al equipo. Evaluar con ella
 * usa estos y no la asignación vigente de las funciones.
 * @param evaluator despliegue de A, o nulo
 * @param evaluatorB despliegue de B, o nulo si el equipo era incompleto
 * @param arbiter despliegue del árbitro, o nulo si el equipo era incompleto */
public record CertifiedDeployments(UUID evaluator, UUID evaluatorB, UUID arbiter) {
  /** Sin calibración (o anterior a la certificación): rigen las asignaciones. */
  public static final CertifiedDeployments NONE = new CertifiedDeployments(null, null, null);

  /** @return si la calibración certificó a B y al árbitro: sin ellos la nota nunca
   *     se publica con A solo */
  public boolean teamCertified() {
    return evaluatorB != null && arbiter != null;
  }
}
