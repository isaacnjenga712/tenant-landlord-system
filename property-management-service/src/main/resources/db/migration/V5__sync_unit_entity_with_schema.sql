-- V5__sync_unit_entity_with_schema.sql
-- Adds columns that the Unit entity expects but V1 didn't create.
-- The entity uses square_feet, the table has square_footage.

ALTER TABLE units ADD COLUMN IF NOT EXISTS square_feet INTEGER;