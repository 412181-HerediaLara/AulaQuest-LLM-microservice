-- Dificultad por tipo: cantidades exactas por tipo y dificultad de un pedido de generación.
-- Columna opcional: las filas existentes quedan en NULL y siguen usando los porcentajes.
ALTER TABLE llm.generation_requests ADD COLUMN distribution JSONB;
