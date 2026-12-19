-- Immutable validation report for each generated schedule run.
ALTER TABLE schedule_run
    ADD COLUMN validation_json JSON NULL AFTER order_results_json;
