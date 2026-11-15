package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractionRoute;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagPage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagPageStore;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia JDBC de las páginas clasificadas de un material (`rag_pages`,
 * HU #3989, tarea 3990). Reemplaza la clasificación previa del documento para
 * que una reindexación no acumule filas obsoletas. */
@Repository
public class RagPageRepository implements RagPageStore {

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Corte por ventana de disponibilidad de las secciones (SDD 18). */
  private final SectionAvailabilityFilter availability;

  /** Sin corte por ventana de disponibilidad.
   * @param jdbcParam plantilla JDBC del datasource propio del servicio. */
  public RagPageRepository(JdbcTemplate jdbcParam) {
    this(jdbcParam, SectionAvailabilityFilter.disabled());
  }

  /** Crea el repositorio con corte por ventana de disponibilidad.
   * @param jdbcParam plantilla JDBC del datasource propio del servicio.
   * @param availabilityParam corte por ventana de disponibilidad */
  @Autowired
  public RagPageRepository(JdbcTemplate jdbcParam, SectionAvailabilityFilter availabilityParam) {
    this.jdbc = jdbcParam;
    this.availability = availabilityParam;
  }

  /** Repositorio nulo para contextos que clasifican sin persistir (pruebas
   * unitarias de la heurística). No toca la base.
   * @return un repositorio que ignora las escrituras y no devuelve páginas */
  public static RagPageRepository noop() {
    return new RagPageRepository(null) {
      @Override
      public void replaceAll(UUID documentId, List<RagPage> pages) {
        // Intencionalmente vacío: no hay base en este contexto.
      }

      @Override
      public List<RagPage> findByDocument(UUID documentId) {
        return List.of();
      }
    };
  }

  /** Reemplaza las páginas de un documento por las recién clasificadas.
   * @param documentId documento cuyas páginas se persisten
   * @param pages páginas clasificadas, en orden */
  @Override
  public void replaceAll(UUID documentId, List<RagPage> pages) {
    jdbc.update("delete from llm.rag_pages where document_id = ?", documentId);
    if (pages == null || pages.isEmpty()) {
      return;
    }
    List<Object[]> batch =
        pages.stream()
            .map(
                page ->
                    new Object[] {
                      UUID.randomUUID(),
                      documentId,
                      documentId,
                      page.pageNumber(),
                      page.pageType().name(),
                      page.extractionRoute().name(),
                      page.characterCount(),
                      page.imageAreaRatio()
                    })
            .toList();
    jdbc.batchUpdate(
        "insert into llm.rag_pages (id, document_id, course_cohort_id, page_number, page_type,"
            + " extraction_route, character_count, image_area_ratio)"
            + " values (?, ?, (select course_cohort_id from llm.rag_documents where id = ?), ?, ?,"
            + " ?, ?, ?)",
        batch);
  }

  /** @param documentId documento a consultar
   * @return las páginas clasificadas del documento, en orden de página; vacío
   *     si su sección está fuera de la ventana de disponibilidad; hoy sin
   *     llamadores productivos, queda como defensa */
  public List<RagPage> findByDocument(UUID documentId) {
    String open = availability.andOpen();
    String openDocument = open.isEmpty()
        ? ""
        : " and exists (select 1 from llm.rag_documents d where d.id = p.document_id" + open + ")";
    return jdbc.query(
        "select p.page_number, p.page_type, p.extraction_route, p.character_count,"
            + " p.image_area_ratio from llm.rag_pages p where p.document_id = ?"
            + openDocument + " order by p.page_number asc",
        (rs, row) ->
            new RagPage(
                rs.getInt("page_number"),
                PageType.valueOf(rs.getString("page_type")),
                ExtractionRoute.valueOf(rs.getString("extraction_route")),
                rs.getInt("character_count"),
                rs.getDouble("image_area_ratio")),
        documentId);
  }
}
