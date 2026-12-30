-- remembers a release, so that a later trace does not hold the account again
ALTER TABLE case_accounts ADD COLUMN released BOOLEAN NOT NULL DEFAULT FALSE;
