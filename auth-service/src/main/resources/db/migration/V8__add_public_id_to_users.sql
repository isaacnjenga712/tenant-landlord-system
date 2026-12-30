-- V8__add_public_id_to_users.sql
-- Adds the missing public_id column to users, matching User.publicId (java.util.UUID).
--
-- The entity declares:
--   @Column(unique = true, nullable = false, updatable = false)
--   private UUID publicId;
--
-- Hibernate ddl-auto=validate requires the column to exist with a compatible
-- type (UUID) and the unique constraint to be present.
--
-- gen_random_uuid() is built into PostgreSQL 13+ (Neon runs PG 18), so no
-- extension is required. The temporary DEFAULT backfills any existing rows
-- before NOT NULL is enforced; the DEFAULT is then dropped so future inserts
-- rely on the entity's @PrePersist (publicId = UUID.randomUUID()).

ALTER TABLE users
    ADD COLUMN IF NOT EXISTS public_id UUID;

-- Backfill existing rows (no-op if the table is empty).
UPDATE users
   SET public_id = gen_random_uuid()
 WHERE public_id IS NULL;

-- Enforce NOT NULL to match the entity.
ALTER TABLE users
    ALTER COLUMN public_id SET NOT NULL;

-- Match @Column(unique = true). Guarded so re-running is safe.
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
          FROM pg_constraint
         WHERE conname = 'users_public_id_key'
           AND conrelid = 'users'::regclass
    ) THEN
        ALTER TABLE users
            ADD CONSTRAINT users_public_id_key UNIQUE (public_id);
    END IF;
END
$$;