-- The name as Text.forSearch writes it: "Nguyễn  Thị Ánh" is found as "nguyen thi anh". The database fills it in
-- itself, so existing accounts have it too, and the previous version can still save names after a rollback.
ALTER TABLE customer ADD COLUMN name_search text NOT NULL GENERATED ALWAYS AS (
    lower(regexp_replace(translate(regexp_replace(normalize(name, NFD), '[\u0300-\u036f]', '', 'g'), 'Đđ', 'dd'),
        '\s+', ' ', 'g'))
) STORED;
