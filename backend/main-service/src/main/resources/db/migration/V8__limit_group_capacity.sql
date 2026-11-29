-- MVP group capacity limit

DO $$
BEGIN
    IF EXISTS (
        SELECT group_id
        FROM group_members
        GROUP BY group_id
        HAVING COUNT(*) > 15
    ) THEN
        RAISE EXCEPTION
            'Existing group has more than 15 registered members';
    END IF;
END $$;

UPDATE groups
SET max_members = 15
WHERE max_members > 15;

ALTER TABLE groups
DROP CONSTRAINT chk_groups_max_members;

ALTER TABLE groups
ADD CONSTRAINT chk_groups_max_members
CHECK (max_members BETWEEN 2 AND 15);