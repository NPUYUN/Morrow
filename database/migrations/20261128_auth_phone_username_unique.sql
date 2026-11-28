-- R18 stores consumer phone numbers in auth_account.username and requires uniqueness
-- within each system. Check this result before applying to an existing database;
-- resolve any returned duplicates before creating the index.
SELECT sys_type, username, COUNT(*) AS account_count
FROM auth_account
GROUP BY sys_type, username
HAVING COUNT(*) > 1;

ALTER TABLE auth_account
    ADD UNIQUE KEY uk_sys_type_username (sys_type, username);
