package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.UUID;

// Frontera HTTP en snake_case del resultado de una propuesta asistida de golden
// set. Suma error (solo si falló).
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SyntheticProposalResponse(
    UUID id,
    String state,
    List<SyntheticCaseProposalResponse> items,
    String error) { }
