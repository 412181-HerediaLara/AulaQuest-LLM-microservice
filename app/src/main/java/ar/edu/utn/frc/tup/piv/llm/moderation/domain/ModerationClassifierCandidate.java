package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;

/** Candidato del Round Robin (EP-08, H04-03): une un clasificador con su id de
 * proveedor, para consultar su breaker antes de llamarlo.
 * @param provider id del proveedor
 * @param classifier clasificador del proveedor */
public record ModerationClassifierCandidate(String provider, ModerationClassifierPort classifier) {

  /** Exige clasificador y normaliza el id nulo. */
  public ModerationClassifierCandidate {
    if (provider == null) {
      provider = "";
    }
    if (classifier == null) {
      throw new IllegalArgumentException("classifier no puede ser null");
    }
  }
}
