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

-- ── 学习计划 ──────────────────────────────────────────────
INSERT INTO study_plans (user_id, space_id, plan_type, title, start_date, end_date, is_long_term, status, source, created_at, updated_at) VALUES
(12, 422, 'RECITE', '每日背诵 《考研英语核心词汇》第1-50词', '2026-07-27', '2026-07-27', 0, 'ACTIVE', 'USER', NOW(6), NOW(6)),
(12, 422, 'PHOTO',  '数学《660题》刷题30道',                '2026-07-27', '2026-07-27', 0, 'ACTIVE', 'USER', NOW(6), NOW(6)),
(12, 422, 'REVIEW', '政治每周复盘：马原第三章',              '2026-07-27', '2026-08-02', 1, 'ACTIVE', 'USER', NOW(6), NOW(6));

-- ── 错题本 ────────────────────────────────────────────────
INSERT INTO wrong_book (user_id, space_id, source_type, source_record_id, question_text, wrong_answer, correct_answer, knowledge_tag, priority, cleaned_by_ai, clean_confidence, error_count, created_at, updated_at) VALUES
(12, 422, 'PHOTO', 0, '求解 lim(x->0) sin3x/x', '=1', '=3', '极限计算', 4, 0, NULL, 1, NOW(6), NOW(6)),
(12, 422, 'PHOTO', 0, '二次函数 y=x^2-4x+3 的对称轴方程', 'x=1', 'x=2', '二次函数', 3, 0, NULL, 1, NOW(6), NOW(6));

-- ── 背诵记录 ──────────────────────────────────────────────
INSERT INTO recite_records (user_id, space_id, reference_text, recited_text, accuracy, missing_words, wrong_words, suggestion, created_at) VALUES
(12, 422, '春眠不觉晓 处处闻啼鸟 夜来风雨声 花落知多少', '春眠不觉晓 处处闻啼鸟 夜来风雨声', 75.0, '["花落知多少"]', '[]', '背诵整体流畅，注意末尾句「花落知多少」的还原。', NOW(6));
