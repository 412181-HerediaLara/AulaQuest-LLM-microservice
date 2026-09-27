package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;

/** Decodifica claims de un JWT sin verificar su firma, usado en modo
 * trust-unsigned-bearer (solo dev/tests). */
final class UnsignedBearerClaims {

  /** Mínima cantidad de segmentos de un JWT para acceder al payload. */
  private static final int MINIMUM_JWT_SEGMENTS = 2;

  /** Usado para parsear el payload JSON del JWT. */
  private final ObjectMapper objectMapper;

  UnsignedBearerClaims(ObjectMapper objectMapperParam) {
    this.objectMapper = objectMapperParam;
  }

  /** @param token JWT sin el prefijo "Bearer "
   * @param claim nombre del claim a leer
   * @return el valor del claim como texto, o {@code null} si no existe */
  String claim(String token, String claim) {
    JsonNode node = payload(token);
    return node != null && node.has(claim) ? node.get(claim).asText() : null;
  }

  /** @param token JWT sin el prefijo "Bearer "
   * @param claim nombre del claim (array o string separado por comas/espacios)
   * @return los valores del claim, vacío si no existe */
  Set<String> listClaim(String token, String claim) {
    Set<String> result = new HashSet<>();
    JsonNode node = payload(token);
    if (node == null || !node.has(claim)) {
      return result;
    }
    JsonNode claimNode = node.get(claim);
    if (claimNode.isArray()) {
      for (JsonNode item : claimNode) {
        result.add(item.asText().trim());
      }
    } else {
      splitInto(claimNode.asText(), result);
    }
    return result;
  }

  private JsonNode payload(String token) {
    try {
      String[] parts = token.split("\\.");
      if (parts.length < MINIMUM_JWT_SEGMENTS) {
        return null;
      }
      return objectMapper.readTree(Base64.getUrlDecoder().decode(parts[1]));
    } catch (Exception ignored) {
      return null;
    }
  }

  private static void splitInto(String csv, Set<String> target) {
    Arrays.stream(csv.split("[,\\s]+")).map(String::trim).filter(s -> !s.isEmpty()).forEach(target::add);
  }
}
