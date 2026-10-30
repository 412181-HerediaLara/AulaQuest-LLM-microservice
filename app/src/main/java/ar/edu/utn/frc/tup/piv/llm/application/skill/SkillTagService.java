package ar.edu.utn.frc.tup.piv.llm.application.skill;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillCatalogTag;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Tag catalog use cases, including centrally governed promotion. */
@Service
public final class SkillTagService {
  /** Catalog persistence. */
  private final SkillCatalogPort catalog;
  /** @param catalogParam tag persistence */
  public SkillTagService(SkillCatalogPort catalogParam) {
    this.catalog = catalogParam;
  }
  /** Creates a custom tag.
   * @param name tag name
   * @param displayName label
   * @param actorId actor
   * @return persisted tag */
  public SkillCatalogTag createCustom(String name, String displayName, UUID actorId) {
    return catalog.upsertTag(new SkillCatalogTag(null, name, displayName, SkillCatalogTag.TagType.CUSTOM), actorId);
  }
  /**
   * Promotes a tag to the central catalogue; the route is gated by {@code
   * llm.skill-admin.write}.
   * @param name tag name
   * @param displayName label
   * @param actorId actor
   * @return central tag
   */
  public SkillCatalogTag promote(String name, String displayName, UUID actorId) {
    return catalog.upsertTag(new SkillCatalogTag(null, name, displayName, SkillCatalogTag.TagType.CENTRAL), actorId);
  }
  /** Lists tags in the requested scope.
   * @param scope visibility scope
   * @param courseId course identifier
   * @return tags */
  public List<SkillCatalogTag> list(String scope, UUID courseId) {
    return catalog.tags(scope, courseId);
  }
}
