-- Each league server proves who it is with its own token.
ALTER TABLE leagues ADD COLUMN token TEXT NOT NULL DEFAULT replace(gen_random_uuid()::text, '-', '');

-- DELETING: being torn down; retried until Server 1 and the deployment are both gone.
ALTER TABLE leagues DROP CONSTRAINT leagues_status_check;
ALTER TABLE leagues ADD CONSTRAINT leagues_status_check CHECK (status IN ('CREATING', 'ACTIVE', 'DELETING'));
