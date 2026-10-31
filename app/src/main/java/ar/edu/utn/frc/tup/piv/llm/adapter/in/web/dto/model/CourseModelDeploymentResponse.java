package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.model;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort.CourseModelOption;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.UUID;

// Suma a ModelDeploymentResponse el tipo, para que Embeddings ofrezca solo
// modelos de embeddings, y la key de la que sale, para mostrar "Mis keys"
// aparte
// de las de la plataforma (HU 10110 y 10112). En el JSON va todo al mismo
// nivel.
/** Un modelo que se puede elegir en un curso.
 * @param model modelo registrado
 * @param kind {@code chat}, {@code embedding} o {@code moderation}
 * @param key key de la que sale el modelo */
public record CourseModelDeploymentResponse(
    @JsonUnwrapped ModelDeploymentResponse model,
    String kind,
    @JsonUnwrapped Key key) {

  /** @param credentialId key de la que sale
   * @param credentialName nombre visible de la key
   * @param credentialScope {@code GLOBAL}, {@code COURSE} o {@code USER}
   * @param mine si la key es de quien pide la lista */
  public record Key(
      @JsonProperty("credential_id") UUID credentialId,
      @JsonProperty("credential_name") String credentialName,
      @JsonProperty("credential_scope") String credentialScope,
      boolean mine) { }

  /** @param option opción del curso
   * @return el DTO de frontera */
  public static CourseModelDeploymentResponse from(CourseModelOption option) {
    return new CourseModelDeploymentResponse(ModelDeploymentResponse.from(option.deployment()), option.kind(),
        new Key(option.credentialId(), option.credentialName(), option.credentialScope(), option.mine()));
  }
}
