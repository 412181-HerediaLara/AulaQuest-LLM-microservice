package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialVersionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RagMaterialVersionQueryServiceTest {
  private static final UUID COURSE_ID = UUID.randomUUID();
  private static final UUID DOCUMENT_ID = UUID.randomUUID();
  private static final String CONTENT_ID = "content-1";

  private final RagMaterialVersionQueryPort versions = mock(RagMaterialVersionQueryPort.class);
  private final RagVersionAuditPort audit = mock(RagVersionAuditPort.class);

  @Test
  void includesTheLatestActivationFromAudit() {
    OffsetDateTime activatedAt = OffsetDateTime.parse("2026-10-10T12:00:00Z");
    var version = new MaterialVersion(
        DOCUMENT_ID, 2, MaterialVersionState.ACTIVE, "hash", activatedAt, null);
    var transition = new RagVersionAuditPort.Transition(
        new RagVersionAuditPort.VersionRef(COURSE_ID, DOCUMENT_ID, CONTENT_ID, 2),
        MaterialVersionState.READY, MaterialVersionState.ACTIVE,
        RagVersionAuditPort.Actor.system(), "activation");
    when(audit.findByMaterial(COURSE_ID, CONTENT_ID)).thenReturn(List.of(
        new RagVersionAuditPort.Recorded(transition, activatedAt)));
    when(versions.findVersions(COURSE_ID, CONTENT_ID)).thenReturn(List.of(version));

    var result = new RagMaterialVersionQueryService(versions, audit)
        .listVersions(COURSE_ID, CONTENT_ID);

    assertThat(result).containsExactly(
        new RagMaterialVersionQueryService.Listing(version, activatedAt));
  }
}
