-- Cuaderno del alumno: la conversación por defecto deja de ser implícita. Los mensajes y la selección
-- de fuentes sin conversación pasan a una conversación «Conversación general» por alumno y curso, y las
-- conversaciones se pueden fijar (pinned_at NULL = no fijada). No se borra nada.
-- Los perfiles con conversation_id NULL (V279) no se tocan: son el predeterminado del alumno.
ALTER TABLE llm.agent_chat_conversations ADD COLUMN pinned_at TIMESTAMPTZ;

-- Un dueño = curso + alumno (un curso es de una sola organización). La organización de un mensaje
-- puede ser NULL (la llena un trigger desde V222): se toma la del curso, como hizo V222.
WITH loose AS (
  SELECT course_cohort_id, learner_id, max(organization_id::text)::uuid AS organization_id,
         min(created_at) AS first_at, max(created_at) AS last_at
    FROM llm.agent_chat_messages WHERE conversation_id IS NULL
   GROUP BY course_cohort_id, learner_id
  UNION ALL
  SELECT course_cohort_id, learner_id, organization_id, updated_at, updated_at
    FROM llm.notebook_conversation_sources WHERE conversation_id IS NULL
),
owners AS (
  SELECT l.course_cohort_id, l.learner_id,
         coalesce(max(l.organization_id::text)::uuid,
                  (SELECT o.organization_id FROM llm.course_organizations o
                    WHERE o.course_id = l.course_cohort_id)) AS organization_id,
         min(l.first_at) AS first_at, max(l.last_at) AS last_at
    FROM loose l GROUP BY l.course_cohort_id, l.learner_id
),
created AS (
  INSERT INTO llm.agent_chat_conversations
         (organization_id, course_cohort_id, learner_id, title, created_at, updated_at)
  SELECT organization_id, course_cohort_id, learner_id, 'Conversación general', first_at, last_at
    FROM owners
  RETURNING id, course_cohort_id, learner_id
),
moved AS (
  UPDATE llm.agent_chat_messages m SET conversation_id = c.id
    FROM created c
   WHERE m.conversation_id IS NULL
     AND m.course_cohort_id = c.course_cohort_id AND m.learner_id = c.learner_id
)
UPDATE llm.notebook_conversation_sources s SET conversation_id = c.id
  FROM created c
 WHERE s.conversation_id IS NULL
   AND s.course_cohort_id = c.course_cohort_id AND s.learner_id = c.learner_id;
