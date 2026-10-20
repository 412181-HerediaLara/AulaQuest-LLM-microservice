package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationRoutingStatus;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;

/** Proveedores de la moderación del chat, de solo lectura.
 * @param routingMode PRIORITY o ROUND_ROBIN
 * @param providers proveedores en el orden del ruteo */
public record ModerationProvidersResponse(
    @JsonProperty("routing_mode") String routingMode,
    @JsonProperty("providers") List<ProviderEntry> providers) {

  /** @param status foto del ruteo
   * @return la respuesta en el formato del contrato */
  public static ModerationProvidersResponse from(ModerationRoutingStatus status) {
    return new ModerationProvidersResponse(status.mode().name(), status.providers().stream()
        .map(p -> new ProviderEntry(p.provider(), p.model(), p.position(),
            new StateEntry(p.state().deciding(), p.state().registered(), p.state().breaker(),
                p.state().timeoutMs())))
        .toList());
  }

  /** @param provider id del proveedor
   * @param model modelo, o null si no está registrado
   * @param position lugar en el orden (1 es el primero), o null si no figura
   * @param state estado en el ruteo, en el mismo objeto del cable */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record ProviderEntry(
      @JsonProperty("provider") String provider,
      @JsonProperty("model") String model,
      @JsonProperty("position") Integer position,
      @JsonUnwrapped StateEntry state) { }

  /** @param deciding si responde en operación normal
   * @param registered si el clasificador está registrado
   * @param breaker CLOSED, HALF_OPEN u OPEN
   * @param timeoutMs timeout propio en ms, o null si usa el general */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record StateEntry(
      @JsonProperty("deciding") boolean deciding,
      @JsonProperty("registered") boolean registered,
      @JsonProperty("breaker") String breaker,
      @JsonProperty("timeout_ms") Long timeoutMs) { }
}
