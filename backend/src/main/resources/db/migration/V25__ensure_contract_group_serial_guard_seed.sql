-- Ensure the singleton group-serial lock row always exists.
-- V12 seeds it, but it is infrastructure (not business data) and must survive any data reset.
-- INSERT IGNORE keeps this idempotent so re-running it is safe.
INSERT IGNORE INTO contract_group_serial_guard (id) VALUES (1);
