-- Idempotent R18 migration for both new and existing local volumes.
USE mall4cloud_auth;

SELECT sys_type, username, COUNT(*) AS account_count
FROM auth_account
WHERE username IS NOT NULL
GROUP BY sys_type, username
HAVING COUNT(*) > 1;

DROP PROCEDURE IF EXISTS morrow_ensure_auth_account_username_key;
DELIMITER $$
CREATE PROCEDURE morrow_ensure_auth_account_username_key()
BEGIN
    DECLARE duplicate_count BIGINT DEFAULT 0;
    DECLARE index_column_count INT DEFAULT 0;
    DECLARE matching_column_count INT DEFAULT 0;
    DECLARE index_non_unique INT DEFAULT 0;

    SELECT COUNT(*) INTO duplicate_count
    FROM (
        SELECT sys_type, username
        FROM auth_account
        WHERE username IS NOT NULL
        GROUP BY sys_type, username
        HAVING COUNT(*) > 1
    ) AS duplicate_accounts;

    IF duplicate_count > 0 THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = 'auth_account has duplicate (sys_type, username); resolve the listed rows before migration';
    END IF;

    SELECT COUNT(*), COALESCE(MAX(non_unique), 1)
      INTO index_column_count, index_non_unique
    FROM information_schema.statistics
    WHERE table_schema = DATABASE()
      AND table_name = 'auth_account'
      AND index_name = 'uk_sys_type_username';

    IF index_column_count = 0 THEN
        ALTER TABLE auth_account
            ADD UNIQUE KEY uk_sys_type_username (sys_type, username);
    ELSE
        SELECT COUNT(*) INTO matching_column_count
        FROM information_schema.statistics
        WHERE table_schema = DATABASE()
          AND table_name = 'auth_account'
          AND index_name = 'uk_sys_type_username'
          AND non_unique = 0
          AND ((seq_in_index = 1 AND column_name = 'sys_type')
            OR (seq_in_index = 2 AND column_name = 'username'));

        IF index_column_count <> 2 OR matching_column_count <> 2 OR index_non_unique <> 0 THEN
            SIGNAL SQLSTATE '45000'
                SET MESSAGE_TEXT = 'uk_sys_type_username exists with an incompatible definition; inspect it before changing the index';
        END IF;
    END IF;
END$$
DELIMITER ;

CALL morrow_ensure_auth_account_username_key();
DROP PROCEDURE morrow_ensure_auth_account_username_key;
