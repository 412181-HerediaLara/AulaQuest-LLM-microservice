package ar.edu.utn.frc.tup.piv.llm.domain.skill;

import java.util.Locale;

/** Normalizes and validates Markdown link destinations. */
final class MarkdownDestinationPolicy {
  /** HTML entity introducer. */
  private static final char AMPERSAND = '&';
  /** Maximum decoding passes for nested encodings. */
  private static final int NORMALIZATION_ATTEMPTS = 3;
  /** Maximum accepted HTML entity length. */
  private static final int MAX_ENTITY_LENGTH = 12;
  /** Radix used to decode hexadecimal entities and escapes. */
  private static final int HEX_RADIX = 16;
  /** Bit shift used to combine percent encoded nibbles. */
  private static final int PERCENT_SHIFT = 4;
  /** Radix used to decode decimal entities. */
  private static final int DECIMAL_RADIX = 10;
  /** First zero-width character ignored in destinations. */
  private static final int ZERO_WIDTH_SPACE = 0x200B;
  /** Last zero-width character ignored in destinations. */
  private static final int ZERO_WIDTH_JOINER = 0x200D;
  /** Byte-order mark ignored in destinations. */
  private static final int BYTE_ORDER_MARK = 0xFEFF;

  private MarkdownDestinationPolicy() { }

  static boolean isRelative(String destination) {
    if (destination == null) {
      return false;
    }
    String value = normalizeDestination(destination);
    if (value.isEmpty() || value.startsWith("//") || value.startsWith("\\")
        || value.contains("\\")) {
      return false;
    }
    int slash = value.indexOf('/');
    int query = value.indexOf('?');
    int fragment = value.indexOf('#');
    int delimiter = value.length();
    if (slash >= 0) {
      delimiter = Math.min(delimiter, slash);
    }
    if (query >= 0) {
      delimiter = Math.min(delimiter, query);
    }
    if (fragment >= 0) {
      delimiter = Math.min(delimiter, fragment);
    }
    int colon = value.indexOf(':');
    if (colon >= 0 && colon < delimiter) {
      return false;
    }
    return !value.toLowerCase(Locale.ROOT).startsWith("www.");
  }

  private static String normalizeDestination(String destination) {
    String value = destination;
    for (int attempt = 0; attempt < NORMALIZATION_ATTEMPTS; attempt++) {
      String decodedEntities = decodeHtmlEntities(value);
      String decodedPercent = decodePercentEncoding(decodedEntities);
      if (value.equals(decodedPercent)) {
        value = decodedPercent;
        break;
      }
      value = decodedPercent;
    }
    StringBuilder normalized = new StringBuilder(value.length());
    value.codePoints().filter(codePoint -> !isIgnorableDestinationCharacter(codePoint))
        .forEach(normalized::appendCodePoint);
    return normalized.toString();
  }

  private static boolean isIgnorableDestinationCharacter(int codePoint) {
    return Character.isWhitespace(codePoint) || Character.isISOControl(codePoint)
        || Character.isSpaceChar(codePoint)
        || (codePoint >= ZERO_WIDTH_SPACE && codePoint <= ZERO_WIDTH_JOINER)
        || codePoint == BYTE_ORDER_MARK;
  }

  private static String decodeHtmlEntities(String value) {
    StringBuilder decoded = new StringBuilder(value.length());
    int index = 0;
    while (index < value.length()) {
      if (value.charAt(index) != AMPERSAND) {
        decoded.append(value.charAt(index));
        index++;
        continue;
      }
      int end = value.indexOf(';', index + 1);
      if (end < 0 || end - index > MAX_ENTITY_LENGTH) {
        decoded.append(AMPERSAND);
        index++;
        continue;
      }
      String entity = value.substring(index + 1, end);
      String replacement = decodeEntity(entity);
      if (replacement == null) {
        decoded.append(AMPERSAND);
        index++;
      } else {
        decoded.append(replacement);
        index = end + 1;
      }
    }
    return decoded.toString();
  }

  private static String decodeEntity(String entity) {
    try {
      if (entity.startsWith("#x") || entity.startsWith("#X")) {
        return new String(Character.toChars(
            Integer.parseInt(entity.substring(2), HEX_RADIX)));
      }
      if (entity.startsWith("#")) {
        return new String(Character.toChars(
            Integer.parseInt(entity.substring(1), DECIMAL_RADIX)));
      }
    } catch (IllegalArgumentException exception) {
      return null;
    }
    return switch (entity) {
      case "amp" -> "&";
      case "lt" -> "<";
      case "gt" -> ">";
      case "quot" -> "\"";
      case "apos" -> "'";
      case "nbsp" -> "\u00a0";
      default -> null;
    };
  }

  private static String decodePercentEncoding(String value) {
    StringBuilder decoded = new StringBuilder(value.length());
    int index = 0;
    while (index < value.length()) {
      if (value.charAt(index) == '%' && index + 2 < value.length()) {
        int high = Character.digit(value.charAt(index + 1), HEX_RADIX);
        int low = Character.digit(value.charAt(index + 2), HEX_RADIX);
        if (high >= 0 && low >= 0) {
          decoded.append((char) ((high << PERCENT_SHIFT) + low));
          index += PERCENT_SHIFT - 1;
          continue;
        }
      }
      decoded.append(value.charAt(index));
      index++;
    }
    return decoded.toString();
  }

}
