-- How far annotations are reconciled with Label Studio (#127): the latest task updated_at read, on
-- its clock. Null: never, so the first pass reads every task.
ALTER TABLE datasets ADD COLUMN ls_reconciled_at timestamptz;
