-- Each dataset's Label Studio numbers its own tasks from 1: a task ID is unique in its dataset only.
ALTER TABLE units DROP CONSTRAINT units_ls_task_id_key;
CREATE INDEX units_ls_task ON units (ls_task_id);
