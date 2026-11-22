package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.baseguide;

import ar.edu.utn.frc.tup.piv.llm.application.service.baseguide.BaseGuideAdminService.Diff;
import ar.edu.utn.frc.tup.piv.llm.application.service.baseguide.BaseGuideAdminService.HistoryEntry;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideVersion;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Cuerpos del contrato HTTP de la guía base del evaluador, en snake_case. */
public interface BaseGuideDtos {
  /** Pedido de una versión nueva.
   * @param text texto completo de la guía
   * @param reason motivo del cambio
   * @param baseVersion versión que el editor tenía cargada
   * @param confirmFloorChange confirmación explícita de un cambio de piso */
  public record SaveRequest(String text, String reason,
      @JsonProperty("base_version") Integer baseVersion,
      @JsonProperty("confirm_floor_change") Boolean confirmFloorChange) { }

  /** Pedido de volver a una versión anterior.
   * @param version versión elegida
   * @param reason motivo del cambio
   * @param baseVersion versión que el editor tenía cargada
   * @param confirmFloorChange confirmación explícita de un cambio de piso */
  public record RevertRequest(Integer version, String reason,
      @JsonProperty("base_version") Integer baseVersion,
      @JsonProperty("confirm_floor_change") Boolean confirmFloorChange) { }

  // Una versión con su texto: número, origen (plataforma, organización o
  // vuelta atrás), motivo, autor, fecha y, si volvió, a qué versión.
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record VersionResponse(int version, String text, String source, String reason,
      @JsonProperty("author_id") UUID authorId, @JsonProperty("created_at") Instant createdAt,
      @JsonProperty("reverted_from") Integer revertedFrom) {
    /** @param value versión de dominio
     * @return el cuerpo equivalente */
    public static VersionResponse of(BaseGuideVersion value) {
      return new VersionResponse(value.number(), value.text(), value.source().name(), value.reason(), value.author(),
          value.createdAt(), value.revertedFrom());
    }
  }

  // Una fila del historial, sin el texto, con la marca de piso modificado y
  // la de versión vigente.
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record HistoryItem(int version, String source, String reason, @JsonProperty("author_id") UUID authorId,
      @JsonProperty("created_at") Instant createdAt, @JsonProperty("reverted_from") Integer revertedFrom,
      @JsonProperty("floor_changed") boolean floorChanged, boolean current) { }

  /** Historial de versiones.
   * @param versions de la más nueva a la más vieja */
  public record HistoryResponse(List<HistoryItem> versions) {
    /** @param entries filas del historial
     * @return el cuerpo equivalente */
    public static HistoryResponse of(List<HistoryEntry> entries) {
      return new HistoryResponse(entries.stream().map(entry -> {
        BaseGuideVersion value = entry.version();
        return new HistoryItem(value.number(), value.source().name(), value.reason(), value.author(),
            value.createdAt(), value.revertedFrom(), value.floorChanged(), entry.current());
      }).toList());
    }
  }

  /** Una línea de la comparación.
   * @param type SAME, ADDED o REMOVED
   * @param text texto de la línea */
  public record DiffLine(String type, String text) { }

  /** Diferencias entre dos versiones.
   * @param from versión base
   * @param to versión nueva
   * @param floorChanged si el piso difiere
   * @param lines líneas del recorrido */
  public record DiffResponse(int from, int to, @JsonProperty("floor_changed") boolean floorChanged,
      List<DiffLine> lines) {
    /** @param diff diferencias de dominio
     * @return el cuerpo equivalente */
    public static DiffResponse of(Diff diff) {
      return new DiffResponse(diff.from(), diff.to(), diff.floorChanged(),
          diff.lines().stream().map(line -> new DiffLine(line.kind().name(), line.text())).toList());
    }
  }
}
