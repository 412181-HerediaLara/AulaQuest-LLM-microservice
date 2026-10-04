-- MOD-H06 · EP-08: Cola persistente de re-moderación (H06-01).
--
-- Guarda los candidatos que quedaron PENDING cuando el clasificador estaba caído, para
-- re-clasificarlos cuando el proveedor vuelve. Es una cola TRANSITORIA (no auditoría permanente):
-- el candidate/context se retienen solo mientras el mensaje está pendiente y se marcan DONE al
-- resolver; la evidencia de largo plazo es de chat (E-7).
--
-- El worker hace SELECT ... FOR UPDATE SKIP LOCKED con límite n, por eso el índice (status, next_attempt_at).
-- attempts / next_attempt_at preparan el backoff y el estado FAILED que llegan en H06-02.

CREATE TABLE IF NOT EXISTS llm.moderation_remoderation_queue (
  id BIGSERIAL PRIMARY KEY,
  message_id VARCHAR(255) NOT NULL,
  course_id VARCHAR(255),
  sender_id VARCHAR(255),
  candidate TEXT NOT NULL,
  context_json JSONB,
  enqueued_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  attempts INT NOT NULL DEFAULT 0,
  next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
  CONSTRAINT moderation_remoderation_queue_status_check CHECK (status IN ('PENDING', 'DONE', 'FAILED'))
);

CREATE INDEX IF NOT EXISTS moderation_remoderation_queue_next_idx
  ON llm.moderation_remoderation_queue (status, next_attempt_at);

-- Idempotencia de la cola: a lo sumo un trabajo PENDING por mensaje (dos requests concurrentes con la
-- misma clave no duplican el re-moderado). Los DONE/FAILED no cuentan, así un mensaje puede reencolarse.
CREATE UNIQUE INDEX IF NOT EXISTS moderation_remoderation_queue_message_pending_uidx
  ON llm.moderation_remoderation_queue (message_id) WHERE status = 'PENDING';