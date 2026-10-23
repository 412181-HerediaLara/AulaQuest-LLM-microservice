package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits;

import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.DateTimeException;
import java.util.Base64;
import java.util.HexFormat;

/** Cursor contextual, no credencial. El SQL siempre vuelve a imponer la cuenta autorizada. */
final class CreditPageCursor {
  /** Límite defensivo del wire. */
  private static final int MAX_LENGTH = 2048;
  /** Campos de la versión uno. */
  private static final int PARTS = 5;
  /** Posición de fecha exclusiva en el wire. */
  private static final int AFTER_AT = 3;
  /** Posición de identidad exclusiva en el wire. */
  private static final int AFTER_ID = 4;

  private CreditPageCursor() { }

  static String binding(Object query) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
          .digest(query.toString().getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 requerido por Java", impossible);
    }
  }

  static Position decode(String cursor, String binding, Instant now) {
    if (cursor == null) {
      return new Position(now, null, null);
    }
    try {
      if (cursor.length() > MAX_LENGTH) {
        throw invalid();
      }
      String[] fields = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|", -1);
      if (fields.length != PARTS || !"1".equals(fields[0]) || !binding.equals(fields[1])) {
        throw invalid();
      }
      var result = new Position(Instant.parse(fields[2]), Instant.parse(fields[AFTER_AT]), fields[AFTER_ID]);
      if (result.watermark().isAfter(now) || result.at().isAfter(result.watermark()) || result.id().isBlank()) {
        throw invalid();
      }
      return result;
    } catch (IllegalArgumentException | DateTimeException malformed) {
      throw new InvalidConsumptionParameterException("cursor", "Cursor inválido o ajeno a la consulta", malformed);
    }
  }

  static String encode(String binding, Position position) {
    String text = "1|" + binding + "|" + position.watermark() + "|" + position.at() + "|" + position.id();
    return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
  }

  static InvalidConsumptionParameterException invalid() {
    return new InvalidConsumptionParameterException("cursor", "Cursor inválido o ajeno a la consulta");
  }

  /** @param watermark cota del recorrido
   * @param at fecha exclusiva
   * @param id identidad exclusiva */
  record Position(Instant watermark, Instant at, String id) { }
}
