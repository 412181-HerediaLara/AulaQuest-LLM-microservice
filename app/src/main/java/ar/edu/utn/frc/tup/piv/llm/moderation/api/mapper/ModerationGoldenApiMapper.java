package ar.edu.utn.frc.tup.piv.llm.moderation.api.mapper;

import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationGoldenVersionsResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationGoldenWriteResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.GoldenWrite;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.GoldenChange;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.GoldenVersion;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import java.util.List;

/** Traduce las versiones del golden al cable (severidad LOW/MEDIUM/HIGH). */
public final class ModerationGoldenApiMapper {

  private ModerationGoldenApiMapper() { }

  /** @param written resultado del alta
   * @return la respuesta del alta */
  public static ModerationGoldenWriteResponse toWrite(GoldenWrite written) {
    return new ModerationGoldenWriteResponse(
        ModerationCorpusApiMapper.toResponse(written.corpusCase()),
        written.goldenVersion(), written.corpusVersion());
  }

  /** @param versions versiones del golden
   * @return la respuesta del listado */
  public static ModerationGoldenVersionsResponse toVersions(List<GoldenVersion> versions) {
    return new ModerationGoldenVersionsResponse(
        versions.stream().map(ModerationGoldenApiMapper::toItem).toList());
  }

  private static ModerationGoldenVersionsResponse.Item toItem(GoldenVersion version) {
    return new ModerationGoldenVersionsResponse.Item(
        new ModerationGoldenVersionsResponse.Identity(version.version(), version.labelsHash(),
            version.parentVersion(), version.caseCount()),
        new ModerationGoldenVersionsResponse.Origin(version.reason(), version.actor(),
            version.createdAt()),
        version.diff().stream().map(ModerationGoldenApiMapper::toChange).toList());
  }

  private static ModerationGoldenVersionsResponse.Change toChange(GoldenChange change) {
    return new ModerationGoldenVersionsResponse.Change(change.caseRef(),
        change.kind().name(), wire(change.from()), wire(change.to()));
  }

  private static String wire(ModerationSeverity severity) {
    return severity == null ? null : severity.wire();
  }
}
