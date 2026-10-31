package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.MaterialSectionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagUnitOrderQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialPlacement;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia JDBC de {@code llm.rag_material_sections} (V180, V191), del filtro
 * de documentos citables en público y del orden de unidad del tutor (HU 11990). */
@Repository
public class MaterialSectionRepository implements MaterialSectionPort, RagUnitOrderQueryPort {
  /** Alta o reemplazo de la sección de un material. */
  private static final String UPSERT =
      "insert into llm.rag_material_sections (course_cohort_id, content_id, course_section_id)"
          + " values (?, ?, ?) on conflict (course_cohort_id, content_id) do update set"
          + " course_section_id = excluded.course_section_id, updated_at = now()";

  /** Alta o reemplazo de la ubicación completa: sección, unidad y orden juntos;
   * los nulos borran los que había (HU 11990). */
  private static final String UPSERT_PLACEMENT =
      "insert into llm.rag_material_sections (course_cohort_id, content_id, course_section_id,"
          + " unit_section_id, unit_order) values (?, ?, ?, ?, ?)"
          + " on conflict (course_cohort_id, content_id) do update set"
          + " course_section_id = excluded.course_section_id,"
          + " unit_section_id = excluded.unit_section_id,"
          + " unit_order = excluded.unit_order,"
          + " updated_at = now()";

  /** Mayor orden de unidad entre los materiales con enlace activo de la sección,
   * por sección propia o por sección de unidad (sub-unidades). */
  private static final String UNIT_ORDER =
      "select max(s.unit_order) from llm.rag_material_sections s"
          + " where s.course_cohort_id = ? and s.unit_order is not null"
          + " and (s.course_section_id = ? or s.unit_section_id = ?)"
          + " and exists (select 1 from llm.rag_material_documents l"
          + " where l.course_cohort_id = s.course_cohort_id and l.content_id = s.content_id"
          + " and l.active = true)";

  /** Documentos activos citables: subidos directo a llm (sin material ni
   * enlace) o con un enlace activo cuyo material tiene sección conocida y
   * abierta, o es de la cohorte. */
  private static final String PUBLIC_DOCUMENTS =
      "select d.id from llm.rag_documents d where d.course_cohort_id = ? and d.active = true and ("
          + " (d.content_id is null and not exists (select 1 from llm.rag_material_documents l"
          + "   where l.document_id = d.id))"
          + " or exists (select 1 from llm.rag_material_documents l"
          + "   join llm.rag_material_sections s on s.course_cohort_id = l.course_cohort_id"
          + "   and s.content_id = l.content_id"
          + "   where l.document_id = d.id and l.active = true"
          + "   and (s.course_section_id is null or s.course_section_id = any(?))))";

  /** Índice del segundo parámetro de secciones de UNIT_SCOPE_DOCUMENTS. */
  private static final int LINKED_SECTIONS_PARAMETER = 3;

  /** Documentos activos del alcance: sin enlaces y sin sección conocida fuera de
   * las dadas, o con un enlace activo cuyo material no tiene fila en
   * rag_material_sections, tiene course_section_id nulo o está en las dadas. */
  private static final String UNIT_SCOPE_DOCUMENTS =
      "select d.id from llm.rag_documents d where d.course_cohort_id = ? and d.active = true and ("
          + " (not exists (select 1 from llm.rag_material_documents l where l.document_id = d.id)"
          + " and not exists (select 1 from llm.rag_material_sections s"
          + " where s.course_cohort_id = d.course_cohort_id and s.content_id = d.content_id"
          + " and s.course_section_id is not null and not (s.course_section_id = any(?))))"
          + " or exists (select 1 from llm.rag_material_documents l"
          + "   left join llm.rag_material_sections s on s.course_cohort_id = l.course_cohort_id"
          + "   and s.content_id = l.content_id"
          + "   where l.document_id = d.id and l.active = true"
          + "   and (s.course_section_id is null or s.course_section_id = any(?))))";

  /** Materiales con enlace activo y sin sección conocida. */
  private static final String WITHOUT_SECTION =
      "select distinct l.content_id from llm.rag_material_documents l"
          + " where l.course_cohort_id = ? and l.active = true and not exists ("
          + " select 1 from llm.rag_material_sections s where s.course_cohort_id = l.course_cohort_id"
          + " and s.content_id = l.content_id) order by l.content_id";

  /** Cohortes con materiales sin sección conocida. */
  private static final String COHORTS_WITH_UNKNOWN =
      "select distinct l.course_cohort_id from llm.rag_material_documents l"
          + " where l.active = true and not exists (select 1 from llm.rag_material_sections s"
          + " where s.course_cohort_id = l.course_cohort_id and s.content_id = l.content_id)";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio */
  public MaterialSectionRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public void put(UUID courseCohortId, String contentId, UUID courseSectionId) {
    jdbc.update(UPSERT, courseCohortId, contentId, courseSectionId);
  }

  /** {@inheritDoc} */
  @Override
  public void putPlacement(UUID courseCohortId, String contentId, MaterialPlacement placement) {
    jdbc.update(UPSERT_PLACEMENT, courseCohortId, contentId, placement.courseSectionId(),
        placement.unitSectionId(), placement.unitOrder());
  }

  /** {@inheritDoc} */
  @Override
  public OptionalInt findUnitOrder(UUID courseCohortId, UUID courseSectionId) {
    if (courseCohortId == null || courseSectionId == null) {
      return OptionalInt.empty();
    }
    Integer maxOrder = jdbc.queryForObject(
        UNIT_ORDER, Integer.class, courseCohortId, courseSectionId, courseSectionId);
    return maxOrder == null ? OptionalInt.empty() : OptionalInt.of(maxOrder);
  }

  /** {@inheritDoc} */
  @Override
  public Set<UUID> publicDocuments(UUID courseCohortId, Set<UUID> openSections) {
    Object[] sections = openSections.toArray();
    return new HashSet<>(jdbc.query(
        PUBLIC_DOCUMENTS,
        statement -> {
          statement.setObject(1, courseCohortId);
          statement.setArray(2, statement.getConnection().createArrayOf("uuid", sections));
        },
        (rs, n) -> rs.getObject("id", UUID.class)));
  }

  /** {@inheritDoc} */
  @Override
  public Set<UUID> unitScopeDocuments(UUID courseCohortId, Set<UUID> sections) {
    Object[] sectionsArray = sections.toArray();
    return new HashSet<>(jdbc.query(
        UNIT_SCOPE_DOCUMENTS,
        statement -> {
          statement.setObject(1, courseCohortId);
          statement.setArray(2, statement.getConnection().createArrayOf("uuid", sectionsArray));
          statement.setArray(
              LINKED_SECTIONS_PARAMETER, statement.getConnection().createArrayOf("uuid", sectionsArray));
        },
        (rs, n) -> rs.getObject("id", UUID.class)));
  }

  /** {@inheritDoc} */
  @Override
  public List<String> materialsWithoutSection(UUID courseCohortId) {
    return jdbc.queryForList(WITHOUT_SECTION, String.class, courseCohortId);
  }

  /** {@inheritDoc} */
  @Override
  public List<UUID> cohortsWithUnknownSections() {
    return jdbc.queryForList(COHORTS_WITH_UNKNOWN, UUID.class);
  }
}
