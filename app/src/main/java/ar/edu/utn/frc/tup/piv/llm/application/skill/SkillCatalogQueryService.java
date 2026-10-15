package ar.edu.utn.frc.tup.piv.llm.application.skill;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Catalog query application service. */
@Service
public final class SkillCatalogQueryService {
  /** Catalog persistence. */
  private final SkillCatalogPort catalog;
  /** @param catalogParam catalog persistence port */
  public SkillCatalogQueryService(SkillCatalogPort catalogParam) {
    this.catalog = catalogParam;
  }
  /** @param query catalog filters
   * @return matching entries */
  public List<SkillCatalogPort.CatalogEntry> search(SkillCatalogPort.CatalogQuery query) {
    return catalog.search(query);
  }
  /** Associates a version with a course.
   * @param versionId version identifier
   * @param courseId course identifier
   * @param order execution order
   * @param actorId actor identifier */
  public void associate(UUID versionId, UUID courseId, int order, UUID actorId) {
    catalog.associate(versionId, courseId, order, actorId);
  }
  /** Reorders course catalog entries.
   * @param courseId course identifier
   * @param versionIds ordered versions
   * @param actorId actor identifier */
  public void reorder(UUID courseId, List<UUID> versionIds, UUID actorId) {
    catalog.reorder(courseId, versionIds, actorId);
  }
  /** Attaches one existing catalog tag to an exact immutable version.
   * @param versionId version identifier
   * @param tag normalized tag name
   * @param actorId actor identifier
   */
  public void attachTag(UUID versionId, String tag, UUID actorId) {
    catalog.attachTag(versionId, tag, actorId);
  }
}
