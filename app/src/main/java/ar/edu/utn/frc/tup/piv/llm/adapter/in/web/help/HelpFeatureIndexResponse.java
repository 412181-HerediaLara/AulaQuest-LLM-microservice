package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpFeatureIndex;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;

/**
 * Respuesta HTTP del índice de guías del Centro de ayuda.
 *
 * @param manual manual vigente, o null si no hay manual activo
 * @param groups capítulos con sus guías
 */
public record HelpFeatureIndexResponse(@JsonInclude(JsonInclude.Include.ALWAYS) ManualInfo manual, List<Group> groups) {

  /**
   * @param audience audiencia del manual
   * @param version versión
   * @param activatedAt instante de activación
   */
  public record ManualInfo(String audience, int version, @JsonProperty("activated_at") Instant activatedAt) {
  }

  /**
   * @param number número del capítulo
   * @param title título del capítulo
   * @param features guías del capítulo
   */
  public record Group(int number, String title, List<Feature> features) {
  }

  /**
   * @param number clave de la guía
   * @param title título
   * @param purpose propósito en texto plano
   */
  public record Feature(String number, String title, String purpose) {
  }

  /**
   * @param index índice del servicio
   * @return respuesta HTTP
   */
  public static HelpFeatureIndexResponse fromDomain(HelpFeatureIndex index) {
    ManualInfo manual = index.manual() == null ? null
        : new ManualInfo(index.manual().audience().name(), index.manual().version(), index.manual().activatedAt());
    return new HelpFeatureIndexResponse(manual, index.groups().stream()
        .map(group -> new Group(group.number(), group.title(), group.features().stream()
            .map(feature -> new Feature(feature.number(), feature.title(), feature.purpose())).toList()))
        .toList());
  }
}
