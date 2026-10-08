package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialVersionQueryService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** #3987 — forma de cada versión en el listado docente. */
class RagMaterialVersionResponseTest {

  private static RagMaterialVersionResponse of(String hash, MaterialVersionState state) {
    return RagMaterialVersionResponse.from(
        new RagMaterialVersionQueryService.Listing(
            new MaterialVersion(UUID.randomUUID(), 1, state, hash, OffsetDateTime.now(), null),
            null));
  }

  @Test
  void theHashIsShortenedToTwelveCharacters() {
    assertThat(of("0123456789abcdef0123", MaterialVersionState.READY).contentHashShort())
        .isEqualTo("0123456789ab");
  }

  @Test
  void aShortOrMissingHashIsKeptAsIs() {
    assertThat(of("abc", MaterialVersionState.READY).contentHashShort()).isEqualTo("abc");
    assertThat(of(null, MaterialVersionState.QUEUED).contentHashShort()).isNull();
  }

  @Test
  void theStateIsLowerCaseAndTheActiveFlagFollowsIt() {
    RagMaterialVersionResponse active = of("h", MaterialVersionState.ACTIVE);

    assertThat(active.state()).isEqualTo("active");
    assertThat(active.active()).isTrue();
    assertThat(of("h", MaterialVersionState.RETIRED).active()).isFalse();
  }
}
