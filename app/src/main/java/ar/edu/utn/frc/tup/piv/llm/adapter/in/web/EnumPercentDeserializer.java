package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import java.io.IOException;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * Lee un mapa de porcentajes cuyas claves son un enum, aceptando la clave en
 * mayúscula ({@code MULTIPLE_CHOICE}) y en snake_case ({@code multiple_choice}).
 * El front compartido pasa todas las claves a snake_case. Una clave repetida
 * o desconocida se rechaza.
 *
 * @param <E> enum que identifica cada clave
 */
public abstract class EnumPercentDeserializer<E extends Enum<E>>
    extends JsonDeserializer<Map<E, Integer>> {

  /** Enum de las claves. */
  private final Class<E> type;

  /**
   * Crea el deserializador.
   *
   * @param typeParam enum de las claves
   */
  protected EnumPercentDeserializer(Class<E> typeParam) {
    super();
    this.type = typeParam;
  }

  @Override
  public final Map<E, Integer> deserialize(JsonParser parser, DeserializationContext context)
      throws IOException {
    if (parser.currentToken() != JsonToken.START_OBJECT) {
      return (Map<E, Integer>) context.handleUnexpectedToken(Map.class, parser);
    }
    Map<E, Integer> result = new EnumMap<>(type);
    while (parser.nextToken() == JsonToken.FIELD_NAME) {
      String name = parser.currentName();
      E key = keyOf(name, context);
      parser.nextToken();
      if (parser.currentToken() == JsonToken.VALUE_NULL) {
        context.reportInputMismatch(type, "El porcentaje de %s no puede ser null", name);
      }
      Integer value = context.readValue(parser, Integer.class);
      if (result.containsKey(key)) {
        context.reportInputMismatch(type, "La clave %s está repetida", name);
      }
      result.put(key, value);
    }
    return result;
  }

  private E keyOf(String name, DeserializationContext context) throws IOException {
    try {
      return Enum.valueOf(type, name.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException exception) {
      return type.cast(context.handleWeirdKey(type, name, "no es un valor válido"));
    }
  }
}
