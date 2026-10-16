package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Solicitud para derivar un Golden Set publicado hacia un nuevo borrador
 * preparado para las claves actuales de un pack de rúbrica.
 * @param goldenSetVersionId versión de Golden Set publicada a clonar */
public record RubricPackDeriveGoldenSetRequest(
    @JsonProperty("golden_set_version_id") UUID goldenSetVersionId) { }
