package ar.edu.utn.frc.tup.piv.llm.application.model;

import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.RubricVersion;
import java.util.UUID;

/** Overlay de desafío junto con su identificador de desafío.
 * @param challengeId owning challenge
 * @param version active overlay version */
public record ChallengeOverlayRow(UUID challengeId, RubricVersion version) { }
