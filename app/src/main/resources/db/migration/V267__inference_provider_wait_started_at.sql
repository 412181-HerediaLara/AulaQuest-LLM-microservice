-- Inferencia de Desafíos Prácticos: cuándo empezó a esperar al proveedor una operación (primer 5xx, 408,
-- 429 o breaker abierto). La ventana de reintento se puede medir desde acá y no desde la aceptación, para que
-- una operación que hizo fila sin fallar no llegue al primer error con la ventana ya gastada.
-- Nullable y sin default: las filas existentes y el código anterior no la necesitan.
ALTER TABLE llm.inference_operations
    ADD COLUMN provider_wait_started_at TIMESTAMPTZ;
