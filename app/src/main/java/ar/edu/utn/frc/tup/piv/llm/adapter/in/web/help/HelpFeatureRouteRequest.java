package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;

// Lote de rutas a guardar: la ruta null o vacía borra la de esa guía.
public record HelpFeatureRouteRequest(@NotNull @Valid List<@NotNull @Valid Entry> items) {

  /**
   * @param featureNumber número de la guía
   * @param route ruta de la app, o null para borrarla
   */
  public record Entry(
      @NotBlank(message = "feature_number es obligatorio") @JsonProperty("feature_number") String featureNumber,
      String route) {
  }
}
