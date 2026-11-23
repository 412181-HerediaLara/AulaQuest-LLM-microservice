package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.SummaryPlanPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.SummaryPlanJson;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.SummaryPlan;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Planes de los resúmenes del cuaderno (V330). Un plan guardado que ya no se puede leer (un
 * catálogo que cambió) se trata como si no existiera. */
@Repository
public class JdbcSummaryPlans implements SummaryPlanPort {
  /** Columnas de un plan. */
  private static final String COLUMNS = "message_id, plan::text as plan, version, updated_at";
  /** Filtro del dueño: organización, curso y alumno. */
  private static final String OWNER = " where organization_id = ? and course_cohort_id = ? and learner_id = ?";
  /** Filtro por organización solo cuando hay una en el scope. */
  private static final String ORGANIZATION_IF_BOUND = " and (?::uuid is null or organization_id = ?)";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio
   * @param organizationsParam organización del pedido */
  public JdbcSummaryPlans(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public void save(UUID courseCohortId, UUID learnerId, UUID messageId, SummaryPlan plan) {
    jdbc.update("insert into llm.notebook_summary_plans (message_id, organization_id, course_cohort_id,"
        + " learner_id, plan) values (?, ?, ?, ?, ?::jsonb) on conflict (message_id) do nothing",
        messageId, organizations.organizationForWrite(), courseCohortId, learnerId, SummaryPlanJson.write(plan));
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Stored> find(UUID courseCohortId, UUID learnerId, UUID messageId) {
    return jdbc.query("select " + COLUMNS + " from llm.notebook_summary_plans" + OWNER + " and message_id = ?",
        (rs, n) -> map(rs), organizations.organizationFilter(), courseCohortId, learnerId, messageId)
        .stream().flatMap(Optional::stream).findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Map<UUID, Stored> findAll(UUID courseCohortId, UUID learnerId, Collection<UUID> messageIds) {
    Map<UUID, Stored> plans = new LinkedHashMap<>();
    if (messageIds.isEmpty()) {
      return plans;
    }
    List<Object> args = new ArrayList<>(List.of(organizations.organizationFilter(), courseCohortId, learnerId));
    args.addAll(messageIds);
    String marks = String.join(", ", java.util.Collections.nCopies(messageIds.size(), "?"));
    jdbc.query("select " + COLUMNS + " from llm.notebook_summary_plans" + OWNER + " and message_id in ("
        + marks + ")", rs -> {
          map(rs).ifPresent(stored -> plans.put(stored.messageId(), stored));
        }, args.toArray());
    return plans;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Stored> update(UUID courseCohortId, UUID learnerId, UUID messageId, SummaryPlan plan,
      int expectedVersion) {
    return jdbc.query("update llm.notebook_summary_plans set plan = ?::jsonb, version = version + 1,"
        + " updated_at = now()" + OWNER + " and message_id = ? and version = ? returning " + COLUMNS,
        (rs, n) -> map(rs), SummaryPlanJson.write(plan), organizations.organizationFilter(), courseCohortId,
        learnerId, messageId, expectedVersion).stream().flatMap(Optional::stream).findFirst();
  }

  // Es el último si no hay un resumen más nuevo en la misma conversación.
  /** {@inheritDoc} */
  @Override
  public Optional<SummaryRef> summary(UUID courseCohortId, UUID learnerId, UUID messageId) {
    return jdbc.query("select m.id, m.conversation_id, not exists (select 1 from llm.agent_chat_messages n"
        + " where n.organization_id = m.organization_id and n.course_cohort_id = m.course_cohort_id"
        + " and n.learner_id = m.learner_id and n.conversation_id is not distinct from m.conversation_id"
        + " and n.role = 'agent' and n.reply_kind = 'summary'"
        + " and (n.created_at, n.id) > (m.created_at, m.id)) as latest"
        + " from llm.agent_chat_messages m where m.organization_id = ? and m.course_cohort_id = ?"
        + " and m.learner_id = ? and m.id = ? and m.role = 'agent' and m.reply_kind = 'summary'",
        (rs, n) -> new SummaryRef(rs.getObject("id", UUID.class), rs.getObject("conversation_id", UUID.class),
            rs.getBoolean("latest")),
        organizations.organizationFilter(), courseCohortId, learnerId, messageId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public int deleteByCohort(UUID courseCohortId) {
    UUID organization = organizations.optionalOrganizationFilter().orElse(null);
    return jdbc.update("delete from llm.notebook_summary_plans where course_cohort_id = ?" + ORGANIZATION_IF_BOUND,
        courseCohortId, organization, organization);
  }

  private static Optional<Stored> map(ResultSet rs) throws SQLException {
    UUID messageId = rs.getObject("message_id", UUID.class);
    int version = rs.getInt("version");
    OffsetDateTime updatedAt = rs.getObject("updated_at", OffsetDateTime.class);
    return SummaryPlanJson.read(rs.getString("plan")).map(plan -> new Stored(messageId, plan, version, updatedAt));
  }
}
