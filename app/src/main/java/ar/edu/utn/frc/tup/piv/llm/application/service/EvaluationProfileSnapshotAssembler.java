package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchors;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionInput;
import com.fasterxml.jackson.core.JsonEncoding;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/** Serializa de forma canónica la rúbrica global capturada al encolar y su
 * hash SHA-256 (F4-03). El JSON es estable: claves y dimensiones en orden
 * fijo, peso con escala 2 y sin datos volátiles, para que el hash sea
 * verificable contra el contenido almacenado. */
public final class EvaluationProfileSnapshotAssembler {

  /** Escala decimal del peso, consistente con NUMERIC(5,2). */
  private static final int WEIGHT_SCALE = 2;

  private EvaluationProfileSnapshotAssembler() { }

  /** JSON canónico de una rúbrica y su hash SHA-256.
   * @param profileVersion versión de perfil, el id de la rúbrica como string
   * @param profileHash SHA-256 hex minúscula del contenido canónico
   * @param profileContent JSON canónico compacto de la rúbrica */
  public record CanonicalProfile(
      String profileVersion, String profileHash, String profileContent) { }

  /** Arma el JSON canónico y el hash, o falla si la rúbrica no compone.
   * @param rubricVersionId versión de rúbrica configurada
   * @param familyScope alcance de la familia de la versión
   * @param rubricKind tipo de rúbrica de la versión
   * @param dimensions dimensiones leídas de la base propia
   * @return el JSON canónico con su hash y versión */
  public static CanonicalProfile assemble(
      UUID rubricVersionId,
      String familyScope,
      String rubricKind,
      List<DimensionInput> dimensions) {
    validate(rubricVersionId, familyScope, rubricKind, dimensions);
    List<DimensionInput> ordered = dimensions.stream()
        .sorted(Comparator.comparing(dimension -> dimension.key().name()))
        .toList();
    String content = toCanonicalJson(rubricVersionId, familyScope, rubricKind, ordered);
    return new CanonicalProfile(rubricVersionId.toString(), sha256(content), content);
  }

  private static void validate(
      UUID rubricVersionId,
      String familyScope,
      String rubricKind,
      List<DimensionInput> dimensions) {
    if (rubricVersionId == null) {
      throw new IllegalArgumentException("La versión de rúbrica es obligatoria");
    }
    if (familyScope == null || familyScope.isBlank()) {
      throw new IllegalArgumentException("El alcance de la familia de rúbrica es obligatorio");
    }
    if (rubricKind == null || rubricKind.isBlank()) {
      throw new IllegalArgumentException("El tipo de rúbrica es obligatorio");
    }
    if (dimensions == null || dimensions.isEmpty()) {
      throw new IllegalStateException(
          "La rúbrica " + rubricVersionId + " debe definir al menos una dimensión del perfil");
    }
    long distinct = dimensions.stream().map(DimensionInput::key).distinct().count();
    if (distinct != dimensions.size()) {
      throw new IllegalStateException("La rúbrica " + rubricVersionId + " repite dimensiones");
    }
    for (DimensionInput dimension : dimensions) {
      requireCompleteDimension(rubricVersionId, dimension);
    }
  }

  private static void requireCompleteDimension(UUID rubricVersionId, DimensionInput dimension) {
    if (dimension == null
        || dimension.key() == null
        || dimension.label() == null
        || dimension.criterion() == null
        || dimension.weight() == null
        || dimension.anchors() == null
        || !(dimension.anchors().absent()
            || dimension.anchors().low() != null
                && dimension.anchors().medium() != null
                && dimension.anchors().high() != null)) {
      throw new IllegalStateException(
          "La rúbrica " + rubricVersionId + " tiene una dimensión incompleta");
    }
  }

  private static String toCanonicalJson(
      UUID rubricVersionId,
      String familyScope,
      String rubricKind,
      List<DimensionInput> dimensions) {
    try {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      try (JsonGenerator generator = new JsonFactory().createGenerator(out, JsonEncoding.UTF8)) {
        generator.writeStartObject();
        generator.writeStringField("rubricVersionId", rubricVersionId.toString());
        generator.writeStringField("familyScope", familyScope);
        generator.writeStringField("rubricKind", rubricKind);
        generator.writeArrayFieldStart("dimensions");
        for (DimensionInput dimension : dimensions) {
          writeDimension(generator, dimension);
        }
        generator.writeEndArray();
        generator.writeEndObject();
      }
      return out.toString(StandardCharsets.UTF_8);
    } catch (IOException failure) {
      throw new IllegalStateException("No se pudo serializar el perfil de rúbrica", failure);
    }
  }

  private static void writeDimension(JsonGenerator generator, DimensionInput dimension)
      throws IOException {
    generator.writeStartObject();
    generator.writeStringField("dimensionKey", dimension.key().name());
    generator.writeStringField("label", dimension.label());
    generator.writeStringField("criterion", dimension.criterion());
    generator.writeFieldName("weight");
    generator.writeNumber(dimension.weight().setScale(WEIGHT_SCALE, RoundingMode.HALF_UP));
    generator.writeFieldName("anchors");
    if (dimension.anchors().absent()) {
      generator.writeNull();
    } else {
      writeAnchors(generator, dimension.anchors());
    }
    generator.writeEndObject();
  }

  private static void writeAnchors(JsonGenerator generator, Anchors anchors) throws IOException {
    generator.writeStartObject();
    writeAnchor(generator, "low", anchors.low());
    writeAnchor(generator, "medium", anchors.medium());
    writeAnchor(generator, "high", anchors.high());
    generator.writeEndObject();
  }

  private static void writeAnchor(JsonGenerator generator, String level, Anchor anchor)
      throws IOException {
    generator.writeObjectFieldStart(level);
    generator.writeStringField("behavior", anchor.behavior());
    if (anchor.referenceScore() == null) {
      generator.writeNullField("referenceScore");
    } else {
      generator.writeNumberField("referenceScore", anchor.referenceScore());
    }
    generator.writeStringField("example", anchor.example());
    generator.writeEndObject();
  }

  private static String sha256(String content) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(content.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException unavailable) {
      throw new IllegalStateException("Algoritmo SHA-256 no disponible en la plataforma", unavailable);
    }
  }
}
