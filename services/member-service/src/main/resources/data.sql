INSERT INTO members (id, member_code, full_name, email, card_status, max_active_loans, created_at)
VALUES
    ('20000000-0000-0000-0000-000000000001', 'MEM-001', 'Nguyễn Văn A', 'nguyenvana@library.local', 'ACTIVE', 5, NOW()),
    ('20000000-0000-0000-0000-000000000002', 'MEM-002', 'Trần Thị B', 'tranthib@library.local', 'SUSPENDED', 5, NOW())
ON CONFLICT (id) DO NOTHING;
