package ar.edu.utn.frc.tup.piv.llm.domain.goldenset;

import java.util.UUID;

/** Versión publicada del Golden Set base de la plataforma, que un curso puede copiar.
 * @param id versión base
 * @param familyId familia base
 * @param name nombre de la familia
 * @param version número de versión
 * @param caseCount casos de la versión */
public record BaseGoldenSetVersion(UUID id, UUID familyId, String name, int version,
    int caseCount) { }
