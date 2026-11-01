UPDATE llm.rag_ingestion_jobs x SET organization_id = co.organization_id FROM llm.course_organizations co WHERE x.organization_id IS NULL AND co.course_id::text = x.course_cohort_id::text;
UPDATE llm.rag_material_sections x SET organization_id = co.organization_id FROM llm.course_organizations co WHERE x.organization_id IS NULL AND co.course_id::text = x.course_cohort_id::text;
