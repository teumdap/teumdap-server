DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = current_schema()
          AND table_name = 'users'
          AND column_name = 'kakao_id'
          AND is_nullable = 'NO'
    ) THEN
        ALTER TABLE users ALTER COLUMN kakao_id DROP NOT NULL;
    END IF;
END;
$$;
