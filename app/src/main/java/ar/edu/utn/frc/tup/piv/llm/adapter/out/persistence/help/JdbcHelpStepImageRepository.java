package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpStepImagePort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpHighlightZone;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpImageContent;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepImage;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Repositorio JDBC de imágenes y detalles de paso de los manuales de ayuda. */
@Repository
public class JdbcHelpStepImageRepository implements HelpStepImagePort {

  /** Serializador de las zonas resaltadas. */
  private static final ObjectMapper JSON = new ObjectMapper();

  /** Tipo de la lista de zonas. */
  private static final TypeReference<List<HelpHighlightZone>> ZONES = new TypeReference<>() { };

  /** Alta de contenido de imagen; una imagen repetida no se vuelve a guardar. */
  private static final String INSERT_IMAGE = """
      INSERT INTO llm.help_manual_images (id, manual_id, sha256, content_type, byte_size, width, height, image_bytes)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?)
      ON CONFLICT (manual_id, sha256) DO NOTHING
      """;

  /** Id de la imagen guardada para un hash del manual. */
  private static final String SELECT_IMAGE_ID =
      "SELECT id FROM llm.help_manual_images WHERE manual_id = ? AND sha256 = ?";

  /** Alta de detalle de paso. */
  private static final String INSERT_DETAIL = """
      INSERT INTO llm.help_manual_step_details (
        manual_id, feature_number, block_type, step_index, rich_text, image_id, alt_text, highlight_zones
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb)
      """;

  /** Detalles de una funcionalidad con las dimensiones de su imagen. */
  private static final String SELECT_BY_FEATURE = """
      SELECT d.feature_number, d.block_type, d.step_index, d.rich_text, d.image_id, d.alt_text,
             d.highlight_zones, i.width, i.height
      FROM llm.help_manual_step_details d
      LEFT JOIN llm.help_manual_images i ON i.id = d.image_id
      WHERE d.manual_id = ? AND d.feature_number = ?
      ORDER BY CASE d.block_type WHEN 'UBICACION' THEN 0 ELSE 1 END, d.step_index
      """;

  /** Solo si la imagen es del manual activo de quien pide. */
  private static final String OF_ACTIVE_MANUAL = """
      FROM llm.help_manual_images i
      WHERE i.id = ?
        AND i.manual_id = (
          SELECT p.id FROM llm.help_manuals p
          WHERE p.status = 'ACTIVE' AND p.audience = ?
            AND (p.organization_id = ? OR p.organization_id IS NULL)
          ORDER BY (p.organization_id IS NULL) LIMIT 1)
      """;

  /** Contenido de una imagen del manual activo. */
  private static final String SELECT_CONTENT =
      "SELECT i.id, i.content_type, i.sha256, i.image_bytes " + OF_ACTIVE_MANUAL;

  /** Hash de una imagen del manual activo, sin traer sus bytes. */
  private static final String SELECT_SHA256 = "SELECT i.sha256 " + OF_ACTIVE_MANUAL;

  /** Plantilla JDBC. */
  private final JdbcTemplate jdbc;

  /** Mapeador de detalles de paso. */
  private final RowMapper<HelpStepDetail> detailMapper = (rs, rowNum) -> {
    UUID imageId = rs.getObject("image_id", UUID.class);
    HelpStepImage image = imageId == null ? null : new HelpStepImage(
        imageId, rs.getString("alt_text"), readZones(rs.getString("highlight_zones")),
        rs.getInt("width"), rs.getInt("height"));
    return new HelpStepDetail(
        rs.getString("feature_number"), HelpBlockType.valueOf(rs.getString("block_type")),
        rs.getInt("step_index"), rs.getString("rich_text"), image);
  };

  /** @param jdbcParam plantilla JDBC */
  public JdbcHelpStepImageRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /**
   * Guarda el contenido y los detalles; las imágenes iguales se guardan una vez.
   * Todo o nada: un fallo a mitad no deja imágenes ni detalles sueltos.
   * @param manualId manual dueño
   * @param images contenido de las imágenes
   * @param details detalles de paso
   */
  @Override
  @Transactional
  public void saveAll(UUID manualId, List<HelpImageContent> images, List<HelpStepDetail> details) {
    List<HelpImageContent> safeImages = images == null ? List.of() : images;
    List<HelpStepDetail> safeDetails = details == null ? List.of() : details;
    Map<UUID, HelpStepImage> dimensions = dimensionsOf(safeDetails);
    // Imágenes con el mismo hash comparten fila: gana el id de la primera.
    Map<String, HelpImageContent> bySha = new LinkedHashMap<>();
    Map<UUID, UUID> canonical = new HashMap<>();
    for (HelpImageContent image : safeImages) {
      if (dimensions.containsKey(image.imageId())) {
        HelpImageContent kept = bySha.computeIfAbsent(image.sha256(), key -> image);
        canonical.put(image.imageId(), kept.imageId());
      }
    }
    for (HelpImageContent image : bySha.values()) {
      UUID stored = saveImage(manualId, image, dimensions.get(image.imageId()));
      replaceCanonical(canonical, image.imageId(), stored);
    }
    for (HelpStepDetail detail : safeDetails) {
      saveDetail(manualId, detail, canonical);
    }
  }

  private static Map<UUID, HelpStepImage> dimensionsOf(List<HelpStepDetail> details) {
    Map<UUID, HelpStepImage> dimensions = new HashMap<>();
    for (HelpStepDetail detail : details) {
      if (detail.image() != null) {
        dimensions.putIfAbsent(detail.image().imageId(), detail.image());
      }
    }
    return dimensions;
  }

  private UUID saveImage(UUID manualId, HelpImageContent image, HelpStepImage size) {
    jdbc.update(INSERT_IMAGE, image.imageId(), manualId, image.sha256(), image.contentType(),
        image.bytes().length, size.width(), size.height(), image.bytes());
    // Si el hash ya estaba guardado (llamada anterior), el id existente gana.
    return jdbc.queryForObject(SELECT_IMAGE_ID, UUID.class, manualId, image.sha256());
  }

  private static void replaceCanonical(Map<UUID, UUID> canonical, UUID from, UUID stored) {
    for (Map.Entry<UUID, UUID> alias : canonical.entrySet()) {
      if (alias.getValue().equals(from)) {
        alias.setValue(stored);
      }
    }
  }

  private void saveDetail(UUID manualId, HelpStepDetail detail, Map<UUID, UUID> canonical) {
    HelpStepImage image = detail.image();
    UUID imageId = image == null ? null : canonical.getOrDefault(image.imageId(), image.imageId());
    jdbc.update(INSERT_DETAIL, manualId, detail.featureNumber(), detail.blockType().name(),
        detail.stepIndex(), detail.richText(), imageId, image == null ? null : image.altText(),
        writeZones(image == null ? null : image.zones()));
  }

  /**
   * Detalles de una funcionalidad del manual.
   * @param manualId manual dueño
   * @param featureNumber clave de funcionalidad
   * @return detalles en orden de apartado y paso
   */
  @Override
  public List<HelpStepDetail> findByFeature(UUID manualId, String featureNumber) {
    return new ArrayList<>(jdbc.query(SELECT_BY_FEATURE, detailMapper, manualId, featureNumber));
  }

  /**
   * Contenido de una imagen del manual activo que le corresponde a quien pide.
   * @param imageId imagen
   * @param audience audiencia
   * @param organizationId organización del llamador
   * @return contenido, o vacío si no corresponde
   */
  @Override
  public Optional<HelpImageContent> findContent(UUID imageId, HelpAudience audience, UUID organizationId) {
    return jdbc.query(SELECT_CONTENT, (rs, rowNum) -> new HelpImageContent(
        rs.getObject("id", UUID.class), rs.getString("content_type"),
        rs.getString("sha256"), rs.getBytes("image_bytes")),
        imageId, audience.name(), organizationId).stream().findFirst();
  }

  /**
   * Hash de una imagen del manual activo que le corresponde a quien pide.
   * @param imageId imagen
   * @param audience audiencia
   * @param organizationId organización del llamador
   * @return hash, o vacío si no corresponde
   */
  @Override
  public Optional<String> findSha256(UUID imageId, HelpAudience audience, UUID organizationId) {
    return jdbc.queryForList(SELECT_SHA256, String.class, imageId, audience.name(), organizationId)
        .stream().findFirst();
  }

  private static String writeZones(List<HelpHighlightZone> zones) {
    try {
      return JSON.writeValueAsString(zones == null ? List.of() : zones);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("No se pudieron serializar las zonas", e);
    }
  }

  private static List<HelpHighlightZone> readZones(String json) throws SQLException {
    if (json == null) {
      return List.of();
    }
    try {
      return JSON.readValue(json, ZONES);
    } catch (JsonProcessingException e) {
      throw new SQLException("Zonas resaltadas ilegibles", e);
    }
  }
}
