package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpFeatureDetail;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpItem;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;

// Respuesta HTTP del detalle de una guía del Centro de ayuda.
public record HelpFeatureDetailResponse(
    String number,
    String title,
    @JsonInclude(JsonInclude.Include.ALWAYS) String route,
    String purpose,
    Group group,
    ManualInfo manual,
    List<String> location,
    List<Block> blocks,
    List<Reference> references) {

  /**
   * @param number número del capítulo
   * @param title título del capítulo
   */
  public record Group(int number, String title) {
  }

  /**
   * @param audience audiencia del manual
   * @param version versión
   * @param activatedAt instante de activación
   */
  public record ManualInfo(String audience, int version, @JsonProperty("activated_at") Instant activatedAt) {
  }

  /**
   * @param type apartado
   * @param label etiqueta para mostrar
   * @param page página del PDF
   * @param items líneas del apartado
   */
  public record Block(String type, String label, int page, List<Item> items) {
  }

  /**
   * @param label etiqueta de la línea, o null
   * @param text texto plano
   * @param richText el mismo texto con negrita; se omite si no la tiene
   * @param image imagen del paso; se omite si no la tiene
   * @param children líneas de lista dependientes
   */
  public record Item(@JsonInclude(JsonInclude.Include.ALWAYS) String label, String text, List<Item> children,
      @JsonProperty("rich_text") @JsonInclude(JsonInclude.Include.NON_NULL) String richText,
      @JsonInclude(JsonInclude.Include.NON_NULL) HelpStepImageResponse image) {
    /** Línea sin negrita ni imagen.
     * @param labelParam etiqueta de la línea, o null
     * @param textParam texto plano
     * @param childrenParam líneas de lista dependientes
     */
    public Item(String labelParam, String textParam, List<Item> childrenParam) {
      this(labelParam, textParam, childrenParam, null, null);
    }
  }

  /**
   * @param number clave de la guía citada
   * @param title título de la guía citada
   */
  public record Reference(String number, String title) {
  }

  /**
   * @param detail detalle del servicio
   * @return respuesta HTTP
   */
  public static HelpFeatureDetailResponse fromDomain(HelpFeatureDetail detail) {
    return new HelpFeatureDetailResponse(
        detail.number(), detail.title(), detail.route(), detail.purpose(),
        new Group(detail.group().number(), detail.group().title()),
        new ManualInfo(detail.manual().audience().name(), detail.manual().version(), detail.manual().activatedAt()),
        detail.location(),
        detail.blocks().stream()
            .map(block -> new Block(block.type().name(), block.type().label(), block.page(), items(block.items())))
            .toList(),
        detail.references().stream().map(ref -> new Reference(ref.number(), ref.title())).toList());
  }

  private static List<Item> items(List<HelpItem> items) {
    return items.stream().map(item -> new Item(item.label(), item.text(), items(item.children()), item.richText(),
        HelpStepImageResponse.fromDomain(item.image()))).toList();
  }
}
