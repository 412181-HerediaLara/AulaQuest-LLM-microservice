-- V204 added these constraints NOT VALID. VALIDATE takes SHARE UPDATE EXCLUSIVE: it scans the table
-- without blocking reads or writes, and it cannot fail because both predicates only widen V165.
ALTER TABLE llm.student_ai_allocation VALIDATE CONSTRAINT student_ai_allocation_source_check;
ALTER TABLE llm.student_ai_allocation VALIDATE CONSTRAINT student_ai_allocation_actor;
