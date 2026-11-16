package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpHighlightZone;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Lee las zonas de una imagen: {@code zona: x y w h; x y w h} (en %). */
public final class HelpZones {

  /** Máximo de zonas por imagen. */
  public static final int MAX_ZONES = 6;

  /** Prefijo del título de la imagen. */
  private static final String PREFIX = "zona:";

  /** Número sin signo, con punto o coma decimal. */
  private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,]\\d+)?");

  /** Valores por zona: x, y, ancho y alto. */
  private static final int VALUES = 4;

  /** Posición del ancho entre los valores. */
  private static final int WIDTH = 2;

  /** Posición del alto entre los valores. */
  private static final int HEIGHT = 3;

  /** Separador de valores. */
  private static final Pattern BLANKS = Pattern.compile("\\s+");

  /** Máximo de x + ancho y de y + alto (tolerancia de redondeo). */
  private static final BigDecimal LIMIT = new BigDecimal("100.5");

  /** Máximo de cada valor, en %. */
  private static final BigDecimal HUNDRED = new BigDecimal("100");

  private HelpZones() {
    // Utilitaria sin estado.
  }

  /**
   * @param title título de la imagen en el Markdown (puede ser null)
   * @return zonas leídas (vacías sin título); vacío si no cumple el formato
   */
  public static Optional<List<HelpHighlightZone>> parse(String title) {
    if (title == null || title.isBlank()) {
      return Optional.of(List.of());
    }
    String trimmed = title.strip();
    if (!trimmed.toLowerCase(Locale.ROOT).startsWith(PREFIX)) {
      return Optional.empty();
    }
    String[] segments = trimmed.substring(PREFIX.length()).split(";", -1);
    if (segments.length > MAX_ZONES) {
      return Optional.empty();
    }
    List<HelpHighlightZone> zones = new ArrayList<>();
    for (String segment : segments) {
      Optional<HelpHighlightZone> zone = zone(segment.strip());
      if (zone.isEmpty()) {
        return Optional.empty();
      }
      zones.add(zone.get());
    }
    return Optional.of(List.copyOf(zones));
  }

  private static Optional<HelpHighlightZone> zone(String segment) {
    String[] tokens = BLANKS.split(segment);
    if (tokens.length != VALUES) {
      return Optional.empty();
    }
    BigDecimal[] values = new BigDecimal[VALUES];
    for (int i = 0; i < VALUES; i++) {
      if (!NUMBER.matcher(tokens[i]).matches()) {
        return Optional.empty();
      }
      values[i] = new BigDecimal(tokens[i].replace(',', '.')).setScale(1, RoundingMode.HALF_UP);
    }
    return isInside(values)
        ? Optional.of(new HelpHighlightZone(values[0].doubleValue(), values[1].doubleValue(),
            values[WIDTH].doubleValue(), values[HEIGHT].doubleValue()))
        : Optional.empty();
  }

  // 0 <= x, y <= 100; 0 < w, h <= 100; x + w e y + h hasta 100,5.
  private static boolean isInside(BigDecimal... v) {
    return v[0].compareTo(HUNDRED) <= 0 && v[1].compareTo(HUNDRED) <= 0
        && v[WIDTH].signum() > 0 && v[WIDTH].compareTo(HUNDRED) <= 0
        && v[HEIGHT].signum() > 0 && v[HEIGHT].compareTo(HUNDRED) <= 0
        && v[0].add(v[WIDTH]).compareTo(LIMIT) <= 0 && v[1].add(v[HEIGHT]).compareTo(LIMIT) <= 0;
  }
}
