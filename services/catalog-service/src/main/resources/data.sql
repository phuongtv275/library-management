INSERT INTO books (id, isbn, title, author, category, published_year, created_at)
VALUES
    ('10000000-0000-0000-0000-000000000001', '978-0134494166', 'Clean Architecture', 'Robert C. Martin', 'Software Engineering', 2017, NOW()),
    ('10000000-0000-0000-0000-000000000002', '978-0134685991', 'Effective Java', 'Joshua Bloch', 'Java Programming', 2018, NOW())
ON CONFLICT (id) DO NOTHING;
