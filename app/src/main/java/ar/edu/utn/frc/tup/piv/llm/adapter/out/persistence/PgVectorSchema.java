package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Optional;
import java.util.regex.Pattern;

/** Consultas y DDL de la parte vectorial del RAG (extensión pgvector, columna
 * {@code rag_chunks.embedding} e índice HNSW), compartidas por la elección de
 * variante de V28, el callback de Flyway y la detección de disponibilidad. */
public final class PgVectorSchema {

  /** Esquema propio del servicio, donde vive la extensión (lo exige el operador
   * {@code OPERATOR(llm.<=>)} de {@link PgVectorStoreAdapter}). */
  public static final String SCHEMA = "llm";
  /** Descripción que Flyway registra para la variante de V28 sin pgvector. */
  public static final String V28_WITHOUT_PGVECTOR_DESCRIPTION =
      "tutor conversations and rag sin pgvector";
  /** Nombres de esquema/tabla aceptados: se interpolan en el SQL. */
  private static final Pattern IDENTIFIER = Pattern.compile("[a-z_][a-z0-9_]*");

  private PgVectorSchema() { }

  /** @param connection conexión a la base del servicio
   * @return {@code true} si el servidor PostgreSQL ofrece la extensión vector
   *     (instalada o no)
   * @throws SQLException si falla la consulta */
  public static boolean vectorAvailable(Connection connection) throws SQLException {
    try (Statement statement = connection.createStatement();
        ResultSet rs =
            statement.executeQuery(
                "select 1 from pg_available_extensions where name = 'vector'")) {
      return rs.next();
    }
  }

  /** @param connection conexión a la base del servicio
   * @param schema esquema propio del servicio
   * @return {@code true} si la extensión está instalada en {@code schema} y
   *     {@code rag_chunks.embedding} es de tipo vector
   * @throws SQLException si falla la consulta */
  public static boolean embeddingColumnReady(Connection connection, String schema)
      throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement(
            "select exists (select 1 from pg_extension e join pg_namespace n on n.oid ="
                + " e.extnamespace where e.extname = 'vector' and n.nspname = ?) and exists"
                + " (select 1 from information_schema.columns where table_schema = ? and"
                + " table_name = 'rag_chunks' and column_name = 'embedding' and udt_name ="
                + " 'vector')")) {
      statement.setString(1, schema);
      statement.setString(2, schema);
      try (ResultSet rs = statement.executeQuery()) {
        return rs.next() && rs.getBoolean(1);
      }
    }
  }

  /** Crea, si faltan, la extensión, la columna de embeddings y el índice HNSW
   * con la misma definición que la V28 original.
   * @param connection conexión a la base del servicio
   * @param schema esquema propio del servicio
   * @throws SQLException si alguna sentencia falla (p. ej. sin permisos) */
  public static void install(Connection connection, String schema) throws SQLException {
    String s = checkedIdentifier(schema);
    try (Statement statement = connection.createStatement()) {
      statement.execute("CREATE EXTENSION IF NOT EXISTS vector SCHEMA " + s);
      statement.execute(
          "ALTER TABLE " + s + ".rag_chunks ADD COLUMN IF NOT EXISTS embedding " + s
              + ".vector(768)");
      statement.execute(
          "CREATE INDEX IF NOT EXISTS rag_chunks_hnsw_idx ON " + s + ".rag_chunks USING hnsw"
              + " (embedding " + s + ".vector_cosine_ops) WITH (m = 16, ef_construction = 64)");
    }
  }

  /** @param connection conexión a la base del servicio
   * @param schema esquema de la tabla de historia de Flyway
   * @param historyTable nombre de la tabla de historia de Flyway
   * @return descripción con la que se aplicó V28, o vacío si todavía no se
   *     aplicó (o no existe la historia)
   * @throws SQLException si falla la consulta */
  public static Optional<String> appliedV28Description(
      Connection connection, String schema, String historyTable) throws SQLException {
    String qualified = checkedIdentifier(schema) + "." + checkedIdentifier(historyTable);
    try (PreparedStatement exists = connection.prepareStatement("select to_regclass(?)")) {
      exists.setString(1, qualified);
      try (ResultSet rs = exists.executeQuery()) {
        if (!rs.next() || rs.getString(1) == null) {
          return Optional.empty();
        }
      }
    }
    try (Statement statement = connection.createStatement();
        ResultSet rs =
            statement.executeQuery(
                "select description from " + qualified + " where version = '28' and success")) {
      return rs.next() ? Optional.ofNullable(rs.getString(1)) : Optional.empty();
    }
  }

  private static String checkedIdentifier(String name) {
    if (name == null || !IDENTIFIER.matcher(name).matches()) {
      throw new IllegalArgumentException("Identificador SQL no válido: " + name);
    }
    return name;
  }
}
