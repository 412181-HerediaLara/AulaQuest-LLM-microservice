package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetBatchLimits;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/** Versiones de Golden Set cuyo detalle se solicita en lote.
 * @param versionIds versiones incluidas en la consulta.
 */
public record GoldenSetDetailsBatchRequest(
    @JsonProperty("version_ids") @JsonAlias("versionIds")
        @NotEmpty @Size(max = GoldenSetBatchLimits.MAX_VERSION_IDS)
        List<@NotNull UUID> versionIds) {
}
