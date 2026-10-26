package ar.edu.utn.frc.tup.piv.llm.application.skill;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillAuthorizationPort;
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
  /** Users authority. */
  private final SkillAuthorizationPort authorization;
  /** @param catalogParam tag persistence
   * @param authorizationParam Users authority */
  public SkillTagService(SkillCatalogPort catalogParam, SkillAuthorizationPort authorizationParam) {
    this.catalog = catalogParam;
    this.authorization = authorizationParam;
  }
  /** Creates a custom tag.
   * @param name tag name
   * @param displayName label
   * @param actorId actor
   * @return persisted tag */
  public SkillCatalogTag createCustom(String name, String displayName, UUID actorId) {
    return catalog.upsertTag(new SkillCatalogTag(null, name, displayName, SkillCatalogTag.TagType.CUSTOM), actorId);
  }
  /** Promotes a tag after Users confirms ADMIN.
   * @param name tag name
   * @param displayName label
   * @param actorId actor
   * @param caller correlation context
   * @return central tag */
  public SkillCatalogTag promote(String name, String displayName, UUID actorId,
      CallerIdentity caller) {
    if (!authorization.isAdmin(actorId, caller)) {
      throw new CodedException(CatalogCodes.FORBIDDEN, "Se requiere autoridad ADMIN");
    }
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
