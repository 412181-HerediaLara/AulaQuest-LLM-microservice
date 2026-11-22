package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt;

import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchOp;
import java.util.List;
import java.util.Objects;

// Respuesta del modelo ya validada y saneada; solo existe sin violaciones.
/**
 * @param message texto para el docente, sin HTML ni enlaces (máximo 1200)
 * @param ops operaciones del parche, en orden; pueden ser vacías
 * @param quickOptions de 0 a 4 opciones rápidas, sin HTML ni enlaces
 * @param stageSuggestion etapa sugerida, o null
 */
public record CopilotReply(String message, List<CopilotPatchOp> ops, List<String> quickOptions,
    CopilotStage stageSuggestion) {

  /** Copias defensivas y mensaje obligatorio. */
  public CopilotReply {
    Objects.requireNonNull(message, "message es obligatorio");
    ops = List.copyOf(ops);
    quickOptions = List.copyOf(quickOptions);
  }
}
