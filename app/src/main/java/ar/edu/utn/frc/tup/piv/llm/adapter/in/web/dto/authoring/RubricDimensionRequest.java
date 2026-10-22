package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchor;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchors;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;

/** Una dimensión de la rúbrica 1..N en el pedido.
 * @param key clave estable, en minúscula
 * @param name nombre visible
 * @param weight peso; las dimensiones suman 100
 * @param description qué evalúa
 * @param anchors anclas bajo, medio y alto */
public record RubricDimensionRequest(
    String key, String name, BigDecimal weight, String description, AnchorsRequest anchors) {

  /** @return la dimensión validada por el dominio */
  public RubricDimensionSpec toDomain() {
    if (anchors == null) {
      throw new IllegalArgumentException("anchors are required");
    }
    return new RubricDimensionSpec(key, name, weight, description,
        new RubricAnchors(AnchorRequest.toDomain(anchors.low()), AnchorRequest.toDomain(anchors.medium()),
            AnchorRequest.toDomain(anchors.high())));
  }

  /** @param low nivel bajo
   * @param medium nivel medio
   * @param high nivel alto */
  public record AnchorsRequest(AnchorRequest low, AnchorRequest medium, AnchorRequest high) { }

  /** @param behavior conducta observable
   * @param referenceScore nota de referencia, entera de 0 a 100
   * @param example ejemplo opcional */
  public record AnchorRequest(
      String behavior, @JsonProperty("reference_score") Integer referenceScore, String example) {

    static RubricAnchor toDomain(AnchorRequest anchor) {
      if (anchor == null || anchor.referenceScore() == null) {
        throw new IllegalArgumentException("each anchor needs behavior and reference_score");
      }
      return new RubricAnchor(anchor.behavior(), anchor.referenceScore(), anchor.example());
    }
  }
}
