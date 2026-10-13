package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.ImportBatch;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.ImportRow;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia de los lotes e ítems de importación de golden-set. */
@Repository
public class GoldenSetImportRepository {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param course curso propietario
   * @param version versión en borrador
   * @param format formato de las filas
   * @param key clave de idempotencia
   * @param actor usuario que crea el lote
   * @param rows filas crudas a importar */
  public record CreateRequest(
      UUID course,
      UUID version,
      String format,
      UUID key,
      UUID actor,
      List<JsonNode> rows) { }

  /** @param j plantilla JDBC del datasource propio del servicio. */
  public GoldenSetImportRepository(JdbcTemplate j) {
    jdbc = j;
  }

  /** @param request solicitud completa de importación
   * @return el lote creado, o el existente si la clave ya se usó */
  public Optional<ImportBatch> create(CreateRequest request) {
    UUID c = request.course();
    UUID v = request.version();
    String f = request.format();
    UUID k = request.key();
    UUID a = request.actor();
    List<JsonNode> rows = request.rows();
    UUID id = UUID.randomUUID();
    int n =
        jdbc.update(
            "insert into llm.import_batches"
                + " (id,course_id,golden_set_version_id,format,idempotency_key,created_by_user_id)"
                + " select ?,?,?,?,?,? where exists (select 1 from llm.golden_set_versions v join"
                + " llm.golden_set_families g on g.id=v.family_id where v.id=? and v.state='DRAFT'"
                + " and g.course_id=? and g.scope='COURSE')",
            id,
            c,
            v,
            f,
            k,
            a,
            v,
            c);
    if (n == 0) {
      return existing(c, k);
    }
    for (int i = 0; i < rows.size(); i++) {
      jdbc.update(
          "insert into llm.import_rows (batch_id,row_number,payload) values (?,?,cast(? as jsonb))",
          id,
          i + 1,
          rows.get(i).toString());
    }
    return Optional.of(new ImportBatch(id, v, f, "DRAFT", rows.size()));
  }

  /** Busca el lote de importación ya creado con esa clave de idempotencia.
   * @param c curso propietario del golden set.
   * @param k clave de idempotencia buscada.
   * @return el lote existente, si lo hay. */
  public Optional<ImportBatch> existing(UUID c, UUID k) {
    return jdbc
        .query(
            "select id,golden_set_version_id,format,state::text as state from llm.import_batches"
                + " where course_id=? and idempotency_key=?",
            (r, n) ->
                new ImportBatch(
                    r.getObject("id", UUID.class),
                    r.getObject("golden_set_version_id", UUID.class),
                    r.getString("format"),
                    r.getString("state"),
                    0),
            c,
            k)
        .stream()
        .findFirst();
  }

  /** Lista las filas de un lote de importación.
   * @param c curso propietario del lote.
   * @param b lote a consultar.
   * @return las filas del lote, en orden. */
  public List<ImportRow> rows(UUID c, UUID b) {
    return jdbc.query(
        "select r.row_number,r.payload::text as payload from llm.import_rows r join"
            + " llm.import_batches b on b.id=r.batch_id where r.batch_id=? and b.course_id=? order"
            + " by r.row_number",
        (r, n) -> new ImportRow(r.getInt(1), r.getString(2)),
        b,
        c);
  }

  /** Reemplaza el contenido de una fila del lote, marcándola para revalidar.
   * @param c curso propietario del lote.
   * @param b lote al que pertenece la fila.
   * @param r número de la fila a reemplazar.
   * @param p contenido corregido de la fila.
   * @return {@code true} si se reemplazó (el lote existe, es del curso */
  public boolean replaceRow(UUID c, UUID b, int r, JsonNode p) {
    return jdbc.update(
            "update llm.import_rows r set payload=cast(? as"
                + " jsonb),state='INVALID',errors='[]'::jsonb from llm.import_batches b where"
                + " r.batch_id=b.id and r.batch_id=? and r.row_number=? and b.course_id=? and"
                + " b.state in ('DRAFT','FAILED')",
            p.toString(),
            b,
            r,
            c)
        == 1;
  }

  /** Marca un lote como en validación.
   * @param c curso propietario del lote.
   * @param b lote a marcar.
   * @return {@code true} si se marcó (el lote existe, es del curso y estaba */
  public boolean beginValidation(UUID c, UUID b) {
    return jdbc.update(
            "update llm.import_batches set state='VALIDATING' where id=? and course_id=? and state"
                + " in ('DRAFT','FAILED')",
            b,
            c)
        == 1;
  }

  /** Registra el resultado de validar una fila del lote.
   * @param b lote al que pertenece la fila.
   * @param r número de la fila validada.
   * @param ok si la fila es válida.
   * @param e errores de validación en JSON, si {@code ok} es {@code false}. */
  public void rowResult(UUID b, int r, boolean ok, String e) {
    jdbc.update(
        "update llm.import_rows set state=?,errors=cast(? as jsonb) where batch_id=? and"
            + " row_number=?",
        ok ? "VALID" : "INVALID",
        e,
        b,
        r);
  }

  /** Cierra la validación de un lote, dejándolo listo para confirmar o
   * marcándolo como fallido.
   * @param b lote a cerrar.
   * @param ok si todas las filas del lote son válidas. */
  public void finishValidation(UUID b, boolean ok) {
    jdbc.update(
        "update llm.import_batches set state=cast(? as llm.import_state) where id=? and"
            + " state='VALIDATING'",
        ok ? "READY" : "FAILED",
        b);
  }

  /** Reclama un lote listo para confirmar (todas sus filas válidas), dejándolo
   * en validación para evitar que otro proceso lo confirme en simultáneo.
   * @param c curso propietario del lote.
   * @param b lote a reclamar.
   * @return la versión de golden set destino, si el lote estaba listo */
  public Optional<UUID> claimReady(UUID c, UUID b) {
    return jdbc
        .query(
            "update llm.import_batches set state='VALIDATING' where id=? and course_id=? and"
                + " state='READY' and not exists (select 1 from llm.import_rows r where"
                + " r.batch_id=? and r.state<>'VALID') returning golden_set_version_id",
            (r, n) -> r.getObject(1, UUID.class),
            b,
            c,
            b)
        .stream()
        .findFirst();
  }

  /** Inserta las filas del lote como casos del golden set destino, a
   * continuación de los casos existentes.
   * @param b lote cuyas filas se insertan como casos.
   * @param v versión de golden set destino. */
  public void insertCases(UUID b, UUID v) {
    jdbc.update(
        "insert into llm.golden_set_cases"
            + " (golden_set_version_id,case_order,review_state,transcript,challenge_context,"
            + "safe_metadata,author,reference_scores,score_justifications) select"
            + " ?,coalesce((select max(case_order)+1 from llm.golden_set_cases where"
            + " golden_set_version_id=?),0)+r.row_number-1,'REVIEWED',r.payload->'transcript',"
            + "r.payload->'challengeContext',coalesce(r.payload->'metadata',"
            + "'{}'::jsonb),r.payload->>'author',r.payload->'referenceScores',coalesce(r.payload->'scoreJustifications','{}'::jsonb)"
            + " from llm.import_rows r where r.batch_id=? order by r.row_number",
        v,
        v,
        b);
  }

  /** Marca un lote de importación como confirmado.
   * @param b lote a confirmar. */
  public void complete(UUID b) {
    jdbc.update(
        "update llm.import_batches set state='COMMITTED',committed_at=now() where id=? and"
            + " state='VALIDATING'",
        b);
  }
}
