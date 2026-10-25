-- Evidence only: received time does not establish causal ordering of publications.
create table llm.rag_material_retirements (
    course_cohort_id uuid not null,
    content_id text not null,
    version integer not null check (version >= 1),
    recorded_at timestamptz not null default clock_timestamp(),
    primary key (course_cohort_id, content_id, version)
);
