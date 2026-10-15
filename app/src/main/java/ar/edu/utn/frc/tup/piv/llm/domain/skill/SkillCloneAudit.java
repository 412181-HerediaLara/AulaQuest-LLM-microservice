package ar.edu.utn.frc.tup.piv.llm.domain.skill;

import java.util.UUID;

/** Audit relation between an origin skill version and an independent clone.
 * @param auditId audit identifier
 * @param originSkillVersionId origin version
 * @param cloneSkillVersionId clone version
 * @param originIncidentId incident */
public record SkillCloneAudit(UUID auditId, UUID originSkillVersionId, UUID cloneSkillVersionId,
    UUID originIncidentId) {
}
