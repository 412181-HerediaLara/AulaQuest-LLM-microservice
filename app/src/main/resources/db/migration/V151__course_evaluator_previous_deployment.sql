-- HU 10113 (tarea 10137): mientras el evaluador nuevo de un curso espera su calibración
-- (PENDING_CALIBRATION), el curso sigue con el evaluador propio que tenía activo, no con el
-- global. Al activarse el nuevo, o al volver a la configuración global, se limpia.
ALTER TABLE llm.course_function_model_config
  ADD COLUMN previous_model_deployment_id UUID REFERENCES llm.model_deployments(id);
