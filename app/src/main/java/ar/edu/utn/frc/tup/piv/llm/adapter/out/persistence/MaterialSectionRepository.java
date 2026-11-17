package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.MaterialSectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialPlacement;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SectionAvailabilityWindow;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia JDBC de {@code llm.rag_material_sections} (V180, V191), del filtro
 * de documentos citables en público y del alcance por unidad del tutor (HU 11990). */
@Repository
public class MaterialSectionRepository implements MaterialSectionPort {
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

  /** Enlace activo de un documento a la sección de su material. */
  private static final String ACTIVE_LINK_SECTION =
      " from llm.rag_material_documents l join llm.rag_material_sections s"
          + " on s.course_cohort_id = l.course_cohort_id and s.content_id = l.content_id"
          + " where l.document_id = d.id and l.active = true";

  /** Igual, sin exigir que el material tenga sección registrada. */
  private static final String ACTIVE_LINK_MAYBE_SECTION =
      " from llm.rag_material_documents l left join llm.rag_material_sections s"
          + " on s.course_cohort_id = l.course_cohort_id and s.content_id = l.content_id"
          + " where l.document_id = d.id and l.active = true";

  /** Documentos cuyo material está solo en secciones conocidas no disponibles.
   * Parámetros, en orden: 1 cohorte; 2, 3 y 4 el mismo arreglo de secciones
   * disponibles (enlace cerrado, ningún enlace abierto, material sin enlace).
   * Queda abierta para sumarle los cerrados por ventana y el paréntesis final. */
  private static final String CLOSED_DOCUMENTS =
      "select d.id from llm.rag_documents d where d.course_cohort_id = ?"
          + " and d.active = true and (("
          + "(exists (select 1" + ACTIVE_LINK_SECTION
          + " and s.course_section_id is not null and not (s.course_section_id = any(?)))"
          + " and not exists (select 1" + ACTIVE_LINK_MAYBE_SECTION
          + " and (s.course_section_id is null or s.course_section_id = any(?))))"
          + " or (not exists (select 1 from llm.rag_material_documents k"
          + " where k.document_id = d.id)"
          + " and exists (select 1 from llm.rag_material_sections s"
          + " where s.course_cohort_id = d.course_cohort_id"
          + " and s.content_id = d.content_id"
          + " and s.course_section_id is not null and not (s.course_section_id = any(?)))))";

  /** Índice del tercer parámetro de secciones de CLOSED_DOCUMENTS; el segundo
   * comparte el índice LINKED_SECTIONS_PARAMETER con UNIT_SCOPE_DOCUMENTS. */
  private static final int CLOSED_UNLINKED_PARAMETER = 4;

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

  /** Documentos activos que un alumno tiene disponibles: solo material de
   * Cursos con sección conocida, de una sección disponible o de la cohorte
   * (sección nula), por un enlace activo o por el content_id del documento.
   * Lo subido directo a llm y el material sin sección conocida quedan afuera. */
  private static final String STUDENT_DOCUMENTS =
      "select d.id from llm.rag_documents d where d.course_cohort_id = ? and d.active = true and ("
          + " exists (select 1 from llm.rag_material_documents l"
          + "   join llm.rag_material_sections s on s.course_cohort_id = l.course_cohort_id"
          + "   and s.content_id = l.content_id"
          + "   where l.document_id = d.id and l.active = true"
          + "   and (s.course_section_id is null or s.course_section_id = any(?)))"
          + " or (not exists (select 1 from llm.rag_material_documents l where l.document_id = d.id)"
          + "   and exists (select 1 from llm.rag_material_sections s"
          + "   where s.course_cohort_id = d.course_cohort_id and s.content_id = d.content_id"
          + "   and (s.course_section_id is null or s.course_section_id = any(?)))))";

  /** Secciones directas o de enlaces activos de los documentos de la cohorte. */
  private static final String DOCUMENT_SECTIONS =
      "select d.id, s.course_section_id from llm.rag_documents d"
          + " left join llm.rag_material_documents l on l.document_id = d.id and l.active = true"
          + " left join llm.rag_material_sections s on s.course_cohort_id = d.course_cohort_id"
          + " and s.content_id = case when l.document_id is null then d.content_id else l.content_id end"
          + " where d.course_cohort_id = ? and d.active = true"
          + " and (l.document_id is not null or not exists (select 1 from llm.rag_material_documents x"
          + " where x.document_id = d.id))";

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

  /** Alta o reemplazo de la ventana de una sección, solo si el cambio es más
   * nuevo que el guardado. Una baja (ambos extremos nulos) también pasa por acá:
   * deja una fila sin límites, que cuenta como abierta pero conserva
   * {@code changed_at} para descartar un evento más viejo que llegue después. */
  private static final String UPSERT_AVAILABILITY =
      "insert into llm.rag_section_availability (course_cohort_id, course_section_id,"
          + " available_from, available_until, changed_at) values (?, ?, ?, ?, ?)"
          + " on conflict (course_cohort_id, course_section_id) do update set"
          + " available_from = excluded.available_from,"
          + " available_until = excluded.available_until,"
          + " changed_at = excluded.changed_at"
          + " where llm.rag_section_availability.changed_at < excluded.changed_at";

  /** Siembra de la ventana desde un material publicado: solo si la sección no
   * tiene fila, con {@code changed_at = -infinity} para que cualquier cambio
   * real la reemplace. Un publish reprocesado nunca pisa un cambio. */
  private static final String SEED_AVAILABILITY =
      "insert into llm.rag_section_availability (course_cohort_id, course_section_id,"
          + " available_from, available_until, changed_at) values (?, ?, ?, ?, '-infinity')"
          + " on conflict (course_cohort_id, course_section_id) do nothing";

  /** Tipo de los arreglos de secciones que recibe Postgres. */
  private static final String UUID_ARRAY = "uuid";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Corte por ventana de disponibilidad de las secciones (SDD 18). */
  private final SectionAvailabilityFilter availability;

  /** Crea el repositorio con corte por ventana de disponibilidad.
   * @param jdbcParam plantilla JDBC del datasource propio
   * @param availabilityParam corte por ventana de disponibilidad */
  public MaterialSectionRepository(JdbcTemplate jdbcParam, SectionAvailabilityFilter availabilityParam) {
    this.jdbc = jdbcParam;
    this.availability = availabilityParam;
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
  public boolean saveAvailability(SectionAvailabilityWindow window) {
    Timestamp changedAt = Timestamp.from(window.changedAt());
    return jdbc.update(UPSERT_AVAILABILITY, window.courseCohortId(), window.sectionId(),
        timestamp(window.availableFrom()), timestamp(window.availableUntil()), changedAt) > 0;
  }

  /** {@inheritDoc} */
  @Override
  public boolean seedAvailability(SectionAvailabilityWindow window) {
    return jdbc.update(SEED_AVAILABILITY, window.courseCohortId(), window.sectionId(),
        timestamp(window.availableFrom()), timestamp(window.availableUntil())) > 0;
  }

  private static Timestamp timestamp(Instant instant) {
    return instant == null ? null : Timestamp.from(instant);
  }

  /** {@inheritDoc} */
  @Override
  public Set<UUID> publicDocuments(UUID courseCohortId, Set<UUID> openSections) {
    Object[] sections = openSections.toArray();
    return new HashSet<>(jdbc.query(
        PUBLIC_DOCUMENTS + availability.andOpen(),
        statement -> {
          statement.setObject(1, courseCohortId);
          statement.setArray(2, statement.getConnection().createArrayOf(UUID_ARRAY, sections));
        },
        (rs, n) -> rs.getObject("id", UUID.class)));
  }

  /** {@inheritDoc} */
  @Override
  public Set<UUID> studentDocuments(UUID courseCohortId, Set<UUID> availableSections) {
    Object[] sections = availableSections.toArray();
    return new HashSet<>(jdbc.query(
        STUDENT_DOCUMENTS + availability.andOpen(),
        statement -> {
          statement.setObject(1, courseCohortId);
          statement.setArray(2, statement.getConnection().createArrayOf(UUID_ARRAY, sections));
          statement.setArray(
              LINKED_SECTIONS_PARAMETER, statement.getConnection().createArrayOf(UUID_ARRAY, sections));
        },
        (rs, n) -> rs.getObject("id", UUID.class)));
  }

  /** {@inheritDoc} */
  @Override
  public Set<UUID> closedDocuments(UUID courseCohortId, Set<UUID> availableSections) {
    Object[] sections = availableSections.toArray();
    return new HashSet<>(jdbc.query(
        CLOSED_DOCUMENTS + availability.orClosed() + ")",
        statement -> {
          statement.setObject(1, courseCohortId);
          statement.setArray(2, statement.getConnection().createArrayOf(UUID_ARRAY, sections));
          statement.setArray(
              LINKED_SECTIONS_PARAMETER, statement.getConnection().createArrayOf(UUID_ARRAY, sections));
          statement.setArray(
              CLOSED_UNLINKED_PARAMETER, statement.getConnection().createArrayOf(UUID_ARRAY, sections));
        },
        (rs, n) -> rs.getObject("id", UUID.class)));
  }

  /** {@inheritDoc} */
  @Override
  public Set<UUID> unitScopeDocuments(UUID courseCohortId, Set<UUID> sections) {
    Object[] sectionsArray = sections.toArray();
    return new HashSet<>(jdbc.query(
        UNIT_SCOPE_DOCUMENTS + availability.andOpen(),
        statement -> {
          statement.setObject(1, courseCohortId);
          statement.setArray(2, statement.getConnection().createArrayOf(UUID_ARRAY, sectionsArray));
          statement.setArray(
              LINKED_SECTIONS_PARAMETER, statement.getConnection().createArrayOf(UUID_ARRAY, sectionsArray));
        },
        (rs, n) -> rs.getObject("id", UUID.class)));
  }

  /** {@inheritDoc} */
  @Override
  public List<DocumentSection> documentSections(UUID courseCohortId) {
    return jdbc.query(DOCUMENT_SECTIONS,
        (rs, n) -> new DocumentSection(rs.getObject("id", UUID.class),
            rs.getObject("course_section_id", UUID.class)), courseCohortId);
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
