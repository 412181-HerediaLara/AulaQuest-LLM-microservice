package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.DimensionRequest;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringLockService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricPreflightResult;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Cuerpos HTTP del modo A (asistido) del armado de rúbrica, en snake_case. */
public final class RubricAssistDtos {

  private RubricAssistDtos() {
  }

  /** @param status bloqueo de la persona
   * @return el bloqueo para el cable */
  public static LockResponse lock(AuthoringLockService.LockStatus status) {
    return new LockResponse(status.blocked(), status.blockedUntil(), status.attemptsUsed());
  }

  /** @param userPrompt user prompt aceptado
   * @param dimensions dimensiones
   * @param caseCount casos a proponer, de 3 a 12 (por defecto, el configurado)
   * @param preflightId validación previa suficiente (solo en la propuesta)
   * @param deploymentId modelo con el que se genera; sin él rige el del generador */
  public record AssistRequest(@JsonProperty("user_prompt") String userPrompt, List<DimensionRequest> dimensions,
      @JsonProperty("case_count") Integer caseCount, @JsonProperty("preflight_id") UUID preflightId,
      @JsonProperty("deployment_id") UUID deploymentId) { }

  /** @param id trabajo
   * @param status QUEUED, RUNNING, COMPLETED o FAILED
   * @param attempts intentos usados
   * @param failureCode motivo del fallo, o {@code null}
   * @param result resultado si terminó, o {@code null} */
  public record JobResponse(UUID id, String status, int attempts, @JsonProperty("failure_code") String failureCode,
      JsonNode result) {

    /** @param job trabajo del asistente
     * @param mapper lector JSON
     * @return el estado para el cable; la validación previa en snake_case */
    public static JobResponse from(AuthoringJob job, ObjectMapper mapper) {
      return new JobResponse(job.id(), job.status().name(), job.attempts(), job.payload().failureCode(),
          result(job, mapper));
    }

    private static JsonNode result(AuthoringJob job, ObjectMapper mapper) {
      String stored = job.payload().result();
      if (stored == null) {
        return null;
      }
      try {
        JsonNode node = mapper.readTree(stored);
        return node.has("fingerprint") ? preflight(mapper.treeToValue(node, RubricPreflightResult.class), mapper)
            : node;
      } catch (JsonProcessingException unreadable) {
        throw new IllegalStateException("El resultado guardado es ilegible", unreadable);
      }
    }

    private static JsonNode preflight(RubricPreflightResult result, ObjectMapper mapper) {
      ObjectNode node = mapper.createObjectNode();
      node.put("sufficient", result.sufficient());
      var missing = node.putArray("missing");
      result.missing().forEach(m -> missing.addObject().put("dimension_key", m.dimensionKey())
          .put("reason", m.reason()));
      return node;
    }
  }

  /** @param blocked si no puede pedir otra validación ni propuesta
   * @param blockedUntil hasta cuándo, o {@code null}
   * @param attemptsUsed insuficientes seguidas que cuentan */
  public record LockResponse(boolean blocked, @JsonProperty("blocked_until") Instant blockedUntil,
      @JsonProperty("attempts_used") int attemptsUsed) { }
}
