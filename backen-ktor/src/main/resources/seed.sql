-- ============================================================
-- 知间 (ZhiJian) Ktor 后端演示种子数据
-- 用途: 配合 Ktor 后端自动迁移使用，源库数据导入即可
-- 密码: 所有演示账号密码均为 demo123
-- ============================================================
SET NAMES utf8mb4;

-- ── 演示账号 ──────────────────────────────────────────────
INSERT INTO users (id, username, password_hash, display_name, avatar_key, grade, created_at, updated_at) VALUES
(12, 'demo',   '$2a$10$q6C0SNV8SQuGQoNHQdSNeeS8KjewVR2Q7uz/hkd6GFPc4VDEkpoie', '演示同学', 'book', '', NOW(6), NOW(6)),
(13, 'cet',    '$2a$10$9aUkP5dopfbJC76un3TwReKFWKx/B4pQ3dpLWJK5KhQaa5dJ6WKzC', '四六级冲刺同学', 'book', '大三', NOW(6), NOW(6)),
(14, 'postgrad','$2a$10$SjB2fSn/vWQ0zOafboSThO4atNqNsxFsRNFHDZbESrzW0xlJne2ga', '考研冲刺同学', 'book', '大四', NOW(6), NOW(6));

-- ── 学习空间 ──────────────────────────────────────────────
INSERT INTO learning_spaces (id, user_id, name, preset_type, goal, exam_date, is_active, is_deleted, created_at, updated_at) VALUES
(422, 12, '考研冲刺',     'POSTGRAD', '上岸目标院校',               '2026-12-20', 1, 0, NOW(6), NOW(6)),
(423, 13, '四六级冲刺空间', 'CET',      'CET6 稳定 500+',            '2026-12-13', 1, 0, NOW(6), NOW(6)),
(424, 14, '考研冲刺空间',  'POSTGRAD',  '政治70+ 英语75+ 专业课120+', '2026-12-19', 1, 0, NOW(6), NOW(6));
