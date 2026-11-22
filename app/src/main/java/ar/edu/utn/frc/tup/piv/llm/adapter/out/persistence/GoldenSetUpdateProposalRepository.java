package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetUpdateProposalPort;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetUpdateProposal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia de las propuestas de actualización de golden-set. */
@Repository
public class GoldenSetUpdateProposalRepository implements GoldenSetUpdateProposalPort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio. */
  public GoldenSetUpdateProposalRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Lista las propuestas de actualización de golden set pendientes.
   * @param courseId curso a consultar.
   * @return propuestas pendientes del curso. */
  @Override
  public List<GoldenSetUpdateProposal> pendingForCourse(UUID courseId) {
    return jdbc.query(
        """
select p.id, p.course_id, p.course_family_id, p.base_version_id, base.version_no as base_version,
  count(c.id) as base_case_count, p.detected_at
from llm.golden_set_update_proposals p
join llm.golden_set_versions base on base.id = p.base_version_id
left join llm.golden_set_cases c on c.golden_set_version_id = base.id
where p.course_id = ? and p.state = 'PENDING'
group by p.id, p.course_id, p.course_family_id, p.base_version_id, base.version_no, p.detected_at
order by p.detected_at desc
""",
        (rs, row) ->
            new GoldenSetUpdateProposal(
                rs.getObject("id", UUID.class),
                rs.getObject("course_id", UUID.class),
                rs.getObject("course_family_id", UUID.class),
                rs.getObject("base_version_id", UUID.class),
                rs.getInt("base_version"),
                rs.getInt("base_case_count"),
                rs.getObject("detected_at", OffsetDateTime.class)),
        courseId);
  }
}
