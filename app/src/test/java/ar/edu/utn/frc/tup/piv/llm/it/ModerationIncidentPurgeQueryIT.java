package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.ModerationIncidentEntity;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.SpringDataModerationIncidentRepository;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** La purga de moderación trae, en la consulta, solo los incidentes de la organización pedida. */
class ModerationIncidentPurgeQueryIT extends AbstractIntegrationIT {

  @Autowired
  private SpringDataModerationIncidentRepository incidents;

  @Test
  void theQueryReturnsOnlyTheIncidentsOfTheRequestedOrganization() {
    UUID orgA = UUID.randomUUID();
    UUID orgB = UUID.randomUUID();
    UUID ofA = insert(orgA);
    UUID ofB = insert(orgB);
    OffsetDateTime cutoff = OffsetDateTime.now().plusMinutes(1);

    assertThat(incidents.findUnpurgedBefore(orgA, cutoff, "CONFIRMED"))
        .extracting(ModerationIncidentEntity::getId).contains(ofA).doesNotContain(ofB);
    assertThat(incidents.findUnpurgedBefore(orgB, cutoff, null))
        .extracting(ModerationIncidentEntity::getId).contains(ofB).doesNotContain(ofA);
    // Sin organización (historial sin dueña): la consulta corre y no trae lo de nadie.
    assertThat(incidents.findUnpurgedBefore(null, cutoff, "CONFIRMED"))
        .extracting(ModerationIncidentEntity::getId).doesNotContain(ofA, ofB);
  }

  private UUID insert(UUID organization) {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.moderation_incidents (id, user_id, course_id, status, created_at, organization_id)"
        + " values (?, 'u', ?, 'CONFIRMED', now() - interval '1 day', ?)", id, UUID.randomUUID().toString(),
        organization);
    return id;
  }
}
