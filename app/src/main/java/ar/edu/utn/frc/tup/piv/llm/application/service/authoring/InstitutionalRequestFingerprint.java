package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.TextNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** Huella de un pedido institucional, sin depender del orden de las
 * claves del JSON. */
final class InstitutionalRequestFingerprint {
  /** Separador de los datos que entran en la huella. */
  private static final char SEPARATOR = '\u001f';

  private InstitutionalRequestFingerprint() { }

  /** @param kind tipo de pedido, para que una clave no valga de un tipo a otro
   * @param parts datos del pedido ya normalizados; los nulos cuentan como vacíos
   * @return SHA-256 en hexadecimal */
  static String of(String kind, Object... parts) {
    var canonical = new StringBuilder(kind);
    for (Object part : parts) {
      canonical.append(SEPARATOR);
      if (part instanceof JsonNode node) {
        canonical.append(canonical(node));
      } else if (part != null) {
        canonical.append(part);
      }
    }
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
          .digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException unavailable) {
      throw new IllegalStateException("SHA-256 no está disponible", unavailable);
    }
  }

  private static String canonical(JsonNode node) {
    if (node.isObject()) {
      var sorted = new TreeMap<String, JsonNode>();
      node.fields().forEachRemaining(field -> sorted.put(field.getKey(), field.getValue()));
      return sorted.entrySet().stream()
          .map(entry -> TextNode.valueOf(entry.getKey()) + ":" + canonical(entry.getValue()))
          .collect(Collectors.joining(",", "{", "}"));
    }
    if (node.isArray()) {
      var items = new ArrayList<String>();
      node.forEach(item -> items.add(canonical(item)));
      return items.stream().collect(Collectors.joining(",", "[", "]"));
    }
    return node.toString();
  }
}
