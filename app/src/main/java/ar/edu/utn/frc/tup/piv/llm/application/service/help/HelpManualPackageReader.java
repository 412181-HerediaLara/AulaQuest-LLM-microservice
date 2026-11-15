package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfTooLargeException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.springframework.stereotype.Component;

/**
 * Abre el ZIP de un manual: {@code manual.md} más {@code img/<id>.<ext>}.
 * Corta al superar el tope descomprimido o las 1000 entradas (bombas de
 * compresión) y valida el nombre de cada entrada.
 */
@Component
public class HelpManualPackageReader {

  /** Máximo de entradas del ZIP. */
  public static final int MAX_ENTRIES = 1000;

  /** Nombre del Markdown. */
  public static final String MANUAL_ENTRY = "manual.md";

  /** Tamaño del búfer de lectura. */
  private static final int BUFFER = 8192;

  /** Marca de orden de bytes de UTF-8. */
  private static final char BOM = '﻿';

  /** Firma local de un ZIP. */
  private static final int[] LOCAL_SIGNATURE = {'P', 'K', 3, 4};

  /** Firma de un ZIP vacío. */
  private static final int[] EMPTY_SIGNATURE = {'P', 'K', 5, 6};

  /** Mensaje cuando el archivo no se puede abrir como ZIP. */
  private static final String NOT_A_ZIP = "El archivo no es un ZIP legible";

  /** Límites de la carga. */
  private final HelpManualLimits limits;

  /**
   * @param limitsParam límites de la carga de manuales
   */
  public HelpManualPackageReader(HelpManualLimits limitsParam) {
    this.limits = limitsParam;
  }

  /**
   * @param zip archivo subido
   * @return paquete validado, con el tope de {@link HelpManualLimits}
   */
  public HelpManualPackage read(byte[] zip) {
    return read(zip, limits.maxFileSizeBytes());
  }

  /**
   * @param zip archivo subido
   * @param maxBytes tope del archivo y del contenido descomprimido
   * @return paquete validado
   * @throws HelpPdfTooLargeException si el archivo supera el tope (413)
   * @throws HelpPdfValidationException si el paquete no cumple (400)
   */
  public HelpManualPackage read(byte[] zip, long maxBytes) {
    if (zip == null || zip.length == 0) {
      throw new HelpPdfValidationException("El archivo está vacío");
    }
    if (zip.length > maxBytes) {
      throw new HelpPdfTooLargeException(
          "El paquete supera el tamaño máximo de " + maxBytes + " bytes");
    }
    if (!startsWith(zip, LOCAL_SIGNATURE) && !startsWith(zip, EMPTY_SIGNATURE)) {
      throw new HelpPdfValidationException(NOT_A_ZIP);
    }
    try {
      return build(unzip(zip, maxBytes));
    } catch (IOException e) {
      throw unreadable(e);
    }
  }

  private static Map<String, byte[]> unzip(byte[] zip, long maxBytes)
      throws IOException {
    Map<String, byte[]> files = new HashMap<>();
    try (ZipInputStream in = new ZipInputStream(
        new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
      long total = 0;
      int count = 0;
      for (ZipEntry entry = in.getNextEntry(); entry != null;
          entry = in.getNextEntry()) {
        count++;
        if (count > MAX_ENTRIES) {
          throw new HelpPdfValidationException(
              "El ZIP tiene más de " + MAX_ENTRIES + " entradas");
        }
        Names.check(entry.getName());
        // Se lee también un directorio: un ZIP podría esconder datos en él y,
        // sin contarlos, getNextEntry los descomprimiría fuera del tope.
        byte[] content = readEntry(in, maxBytes - total);
        total += content.length;
        if (entry.isDirectory()) {
          continue;
        }
        if (files.put(entry.getName(), content) != null) {
          throw new HelpPdfValidationException(
              "El ZIP repite la entrada «" + entry.getName() + "»");
        }
      }
    }
    return files;
  }

  private static HelpPdfValidationException unreadable(IOException cause) {
    HelpPdfValidationException error =
        new HelpPdfValidationException(NOT_A_ZIP);
    error.initCause(cause);
    return error;
  }

  private static boolean startsWith(byte[] bytes, int... signature) {
    if (bytes.length < signature.length) {
      return false;
    }
    for (int i = 0; i < signature.length; i++) {
      if (bytes[i] != signature[i]) {
        return false;
      }
    }
    return true;
  }

  // Lee la entrada actual y corta en cuanto supera lo que queda del tope.
  private static byte[] readEntry(InputStream in, long remaining)
      throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buffer = new byte[BUFFER];
    long read = 0;
    for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
      read += n;
      if (read > remaining) {
        throw new HelpPdfValidationException(
            "El contenido descomprimido supera el tope permitido");
      }
      out.write(buffer, 0, n);
    }
    return out.toByteArray();
  }

  private static HelpManualPackage build(Map<String, byte[]> files) {
    byte[] markdown = files.remove(MANUAL_ENTRY);
    if (markdown == null) {
      throw new HelpPdfValidationException(
          "Falta manual.md en la raíz del ZIP");
    }
    return new HelpManualPackage(decode(markdown), Map.copyOf(files));
  }

  private static String decode(byte[] bytes) {
    try {
      String text = StandardCharsets.UTF_8.newDecoder()
          .onMalformedInput(CodingErrorAction.REPORT)
          .onUnmappableCharacter(CodingErrorAction.REPORT)
          .decode(ByteBuffer.wrap(bytes)).toString();
      return !text.isEmpty() && text.charAt(0) == BOM
          ? text.substring(1) : text;
    } catch (CharacterCodingException e) {
      HelpPdfValidationException error =
          new HelpPdfValidationException("manual.md no es UTF-8 válido");
      error.initCause(e);
      throw error;
    }
  }

  /** Reglas sobre el nombre de cada entrada. */
  private static final class Names {

    /** Imagen permitida. */
    private static final Pattern IMAGE_ENTRY = Pattern.compile(
        "^img/[A-Za-z0-9_-]{1,40}\\.(webp|png|jpg|jpeg)$");

    /** Letra de unidad al comienzo de un nombre. */
    private static final Pattern DRIVE = Pattern.compile("^[A-Za-z]:.*");

    static void check(String name) {
      if (name.contains("..") || name.startsWith("/")
          || name.contains("\\") || DRIVE.matcher(name).matches()) {
        throw new HelpPdfValidationException(
            "El ZIP tiene una entrada con un nombre no permitido: «"
                + name + "»");
      }
      if (name.endsWith("/")) {
        return;
      }
      String lower = name.toLowerCase(Locale.ROOT);
      if (lower.endsWith(".html") || lower.endsWith(".htm")) {
        throw new HelpPdfValidationException("El ZIP trae «" + name
            + "»: es la exportación de Docs sin convertir. Convertila a "
            + "Markdown con la pantalla de carga antes de subirla");
      }
      if (!MANUAL_ENTRY.equals(name)
          && !IMAGE_ENTRY.matcher(name).matches()) {
        throw new HelpPdfValidationException(
            "El ZIP trae una entrada no permitida: «" + name
                + "». Solo se admiten manual.md e "
                + "img/<nombre>.(webp|png|jpg|jpeg)");
      }
    }
  }
}
