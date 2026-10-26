package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Solicitud para publicar un pack validando un Golden Set publicado.
 * @param goldenSetVersionId versión de Golden Set elegida */
public record RubricPackPublishRequest(
    @JsonProperty("golden_set_version_id") UUID goldenSetVersionId) { }
