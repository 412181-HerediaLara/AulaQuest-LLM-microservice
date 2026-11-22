-- Course-scoped rule sets are immutable snapshots; changes create a new version.
CREATE UNIQUE INDEX evaluation_doubts_scope_uq
  ON llm.evaluation_doubts (attempt_id, organization_id, course_cohort_id);
CREATE TABLE llm.teacher_rule_sets (
  organization_id UUID NOT NULL,
  course_cohort_id UUID NOT NULL,
  version BIGINT NOT NULL CHECK (version >= 0),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  created_by UUID NOT NULL,
  PRIMARY KEY (organization_id, course_cohort_id, version)
);

CREATE TABLE llm.teacher_evaluator_rules (
  id UUID PRIMARY KEY,
  organization_id UUID NOT NULL,
  course_cohort_id UUID NOT NULL,
  origin_attempt_id UUID NOT NULL,
  criterion TEXT NOT NULL CHECK (length(trim(criterion)) BETWEEN 1 AND 300),
  dimension TEXT,
  state TEXT NOT NULL CHECK (state IN ('PROPOSED', 'APPROVED', 'REJECTED', 'RETIRED')),
  proposed_by TEXT NOT NULL CHECK (proposed_by = 'SYSTEM'),
  approved_by UUID,
  entered_version BIGINT,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (id, organization_id, course_cohort_id),
  FOREIGN KEY (origin_attempt_id, organization_id, course_cohort_id)
    REFERENCES llm.evaluation_doubts(attempt_id, organization_id, course_cohort_id),
  FOREIGN KEY (organization_id, course_cohort_id, entered_version)
    REFERENCES llm.teacher_rule_sets(organization_id, course_cohort_id, version),
  CHECK ((state IN ('APPROVED', 'RETIRED')) = (approved_by IS NOT NULL AND entered_version IS NOT NULL))
);

CREATE UNIQUE INDEX teacher_evaluator_rules_one_open_proposal
  ON llm.teacher_evaluator_rules (organization_id, course_cohort_id, origin_attempt_id)
  WHERE state = 'PROPOSED';

CREATE INDEX teacher_evaluator_rules_course_state_idx
  ON llm.teacher_evaluator_rules(course_cohort_id, state);

-- Copy the actual criterion into each set so later edits cannot change a calibrated run.
CREATE TABLE llm.teacher_rule_set_members (
  organization_id UUID NOT NULL,
  course_cohort_id UUID NOT NULL,
  version BIGINT NOT NULL,
  rule_id UUID NOT NULL,
  criterion TEXT NOT NULL CHECK (length(trim(criterion)) BETWEEN 1 AND 300),
  dimension TEXT,
  PRIMARY KEY (organization_id, course_cohort_id, version, rule_id),
  FOREIGN KEY (rule_id, organization_id, course_cohort_id)
    REFERENCES llm.teacher_evaluator_rules(id, organization_id, course_cohort_id),
  FOREIGN KEY (organization_id, course_cohort_id, version)
    REFERENCES llm.teacher_rule_sets(organization_id, course_cohort_id, version)
);

CREATE TABLE llm.calibration_teacher_rule_sets (
  calibration_run_id UUID PRIMARY KEY REFERENCES llm.calibration_runs(id),
  organization_id UUID NOT NULL,
  course_cohort_id UUID NOT NULL,
  version BIGINT NOT NULL,
  FOREIGN KEY (organization_id, course_cohort_id, version)
    REFERENCES llm.teacher_rule_sets(organization_id, course_cohort_id, version)
);

-- Conflicts are kept as references, not as copies of another rule or a case.
CREATE TABLE llm.teacher_rule_conflicts (
  proposal_id UUID NOT NULL,
  approved_rule_id UUID NOT NULL,
  organization_id UUID NOT NULL,
  course_cohort_id UUID NOT NULL,
  FOREIGN KEY (proposal_id, organization_id, course_cohort_id)
    REFERENCES llm.teacher_evaluator_rules(id, organization_id, course_cohort_id),
  FOREIGN KEY (approved_rule_id, organization_id, course_cohort_id)
    REFERENCES llm.teacher_evaluator_rules(id, organization_id, course_cohort_id),
  PRIMARY KEY (proposal_id, approved_rule_id),
  CHECK (proposal_id <> approved_rule_id)
);

-- A calibration must keep the exact approved text even after later decisions.
CREATE TRIGGER teacher_rule_sets_immutable BEFORE UPDATE OR DELETE ON llm.teacher_rule_sets
  FOR EACH ROW EXECUTE FUNCTION llm.prevent_mutation();
CREATE TRIGGER teacher_rule_set_members_immutable BEFORE UPDATE OR DELETE ON llm.teacher_rule_set_members
  FOR EACH ROW EXECUTE FUNCTION llm.prevent_mutation();
CREATE TRIGGER calibration_teacher_rule_sets_immutable BEFORE UPDATE OR DELETE ON llm.calibration_teacher_rule_sets
  FOR EACH ROW EXECUTE FUNCTION llm.prevent_mutation();
