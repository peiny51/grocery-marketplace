-- Category navigation now follows name order instead of a manual priority.
ALTER TABLE categories DROP COLUMN sort_order;
