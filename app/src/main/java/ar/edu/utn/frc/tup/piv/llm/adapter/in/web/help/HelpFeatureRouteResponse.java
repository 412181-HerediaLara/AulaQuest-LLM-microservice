package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpFeatureRouteService;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

// Respuesta HTTP del listado de rutas de pantalla de las guías.
public record HelpFeatureRouteResponse(
    String audience,
    @JsonProperty("manual_version") int manualVersion,
    List<Item> items,
    List<Orphan> orphans,
    @JsonProperty("items_page") @JsonInclude(JsonInclude.Include.NON_NULL) Page itemsPage,
    @JsonProperty("orphans_page") @JsonInclude(JsonInclude.Include.NON_NULL) Page orphansPage) {

  /**
   * @param number página, desde cero
   * @param size filas por página
   * @param totalItems filas totales
   * @param totalPages páginas totales
   */
  public record Page(
      int number,
      int size,
      @JsonProperty("total_items") int totalItems,
      @JsonProperty("total_pages") int totalPages) {
  }

  /**
   * @param featureNumber número de la guía
   * @param featureTitle título de la guía
   * @param route ruta, o null
   */
  public record Item(
      @JsonProperty("feature_number") String featureNumber,
      @JsonProperty("feature_title") String featureTitle,
      @JsonInclude(JsonInclude.Include.ALWAYS) String route) {
  }

  /**
   * @param featureTitle título guardado
   * @param route ruta guardada
   */
  public record Orphan(@JsonProperty("feature_title") String featureTitle, String route) {
  }

  /**
   * @param listing listado del servicio
   * @return respuesta HTTP
   */
  public static HelpFeatureRouteResponse fromDomain(HelpFeatureRouteService.Listing listing) {
    return new HelpFeatureRouteResponse(
        listing.audience().name(), listing.manualVersion(),
        listing.items().stream().map(i -> new Item(i.featureNumber(), i.featureTitle(), i.route())).toList(),
        listing.orphans().stream().map(o -> new Orphan(o.featureTitle(), o.route())).toList(),
        page(listing.itemsPage()), page(listing.orphansPage()));
  }

  private static Page page(HelpFeatureRouteService.PageInfo info) {
    return info == null ? null
        : new Page(info.number(), info.size(), info.totalItems(), info.totalPages());
  }
}
