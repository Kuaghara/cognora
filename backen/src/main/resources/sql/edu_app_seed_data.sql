-- ============================================================
-- EduApp seed data
-- Usage: run after edu_app_schema.sql
-- ============================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

INSERT INTO users (id, username, password_hash, display_name, avatar_key, grade, created_at, updated_at)
VALUES
    (1, 'demo', '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy', '演示同学', 'book', '大四', '2026-03-21 09:00:00.000000', '2026-03-21 09:00:00.000000'),
    (2, 'tester', '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy', '测试同学', 'star', '大二', '2026-03-21 09:00:00.000000', '2026-03-21 09:00:00.000000');

INSERT INTO learning_spaces (id, user_id, name, preset_type, goal, exam_date, is_active, is_deleted, created_at, updated_at)
VALUES
    (1, 1, '我的自定义空间', 'CUSTOM', '先稳定每日学习节奏', NULL, 1, 0, '2026-03-21 09:05:00.000000', '2026-03-21 09:05:00.000000'),
    (2, 1, '考研冲刺空间', 'POSTGRAD', '总分 380+，政治不拖后腿', '2026-12-20', 0, 0, '2026-03-21 09:06:00.000000', '2026-03-21 09:06:00.000000'),
    (3, 1, '英语四六级冲刺空间', 'CET', '六级 550+', '2026-06-13', 0, 0, '2026-03-21 09:07:00.000000', '2026-03-21 09:07:00.000000'),
    (4, 2, '测试自定义空间', 'CUSTOM', NULL, NULL, 1, 0, '2026-03-21 09:08:00.000000', '2026-03-21 09:08:00.000000');

INSERT INTO assistant_personas (id, user_id, space_id, assistant_name, assistant_avatar_key, assistant_bio, tone, response_style, proactive_plan, created_at, updated_at)
VALUES
    (1, 1, 1, '学习教练', 'coach', '以可执行计划为中心，帮助你形成稳定闭环。', '鼓励型', '步骤清晰', 1, '2026-03-21 09:10:00.000000', '2026-03-21 09:10:00.000000'),
    (2, 1, 2, '上岸助教', 'book', '聚焦考研关键科目和节奏管理，强调真题复盘。', '严格型', '步骤清晰', 1, '2026-03-21 09:10:00.000000', '2026-03-21 09:10:00.000000'),
    (3, 1, 3, '四六级助教', 'star', '针对词汇、听力、阅读、写作四线推进。', '鼓励型', '简洁结论', 1, '2026-03-21 09:10:00.000000', '2026-03-21 09:10:00.000000'),
    (4, 2, 4, '学习教练', 'coach', '按学习记录给出复盘建议。', '鼓励型', '步骤清晰', 1, '2026-03-21 09:10:00.000000', '2026-03-21 09:10:00.000000');

INSERT INTO space_workspace_configs (id, user_id, space_id, secondary_features_json, created_at, updated_at)
VALUES
    (1, 1, 1, '["photo_solve","recite_image_check","voice_recognition","more_placeholder"]', '2026-03-21 09:12:00.000000', '2026-03-21 09:12:00.000000'),
    (2, 1, 2, '["photo_solve","voice_recognition","postgrad_past_exam_checkin","postgrad_major_progress"]', '2026-03-21 09:12:00.000000', '2026-03-21 09:12:00.000000'),
    (3, 1, 3, '["cet_vocab_challenge","cet_listening_timer","cet_writing_templates","cet_reading_timer"]', '2026-03-21 09:12:00.000000', '2026-03-21 09:12:00.000000'),
    (4, 2, 4, '["photo_solve","recite_image_check","voice_recognition","more_placeholder"]', '2026-03-21 09:12:00.000000', '2026-03-21 09:12:00.000000');

INSERT INTO space_curated_content (id, space_id, category, title, summary, content, tags_json, sort_order, is_enabled, updated_at)
VALUES
    (1, 2, '初试规划', '真题年份推进法', '先做近五年，再回溯补齐。', '建议按 2025->2021 顺序首轮过题，记录错题标签后再做二刷。', '["真题","复盘"]', 10, 1, '2026-03-21 09:20:00.000000'),
    (2, 2, '复试准备', '复试材料四件套', '简历、项目、专业基础、英文问答。', '复试前两周每天 30 分钟英文自我介绍与问答演练，形成固定模板。', '["复试","口语"]', 20, 1, '2026-03-21 09:20:00.000000'),
    (3, 3, '词汇', '30 天词汇闯关节奏', '每天 120 新词 + 300 复习。', '早中晚三段记忆：新词-巩固-回顾，周末统一错词回收。', '["词汇","节奏"]', 10, 1, '2026-03-21 09:20:00.000000'),
    (4, 3, '听力', '精听四步法', '听前预测、首听抓意、二听细节、复述复盘。', '每段材料至少二听，记录连读弱读和高频场景词。', '["听力","精听"]', 20, 1, '2026-03-21 09:20:00.000000');

INSERT INTO recite_articles (id, user_id, title, content, source_label, is_builtin, is_deleted, created_at, updated_at)
VALUES
    (1, 2, '大学英语写作模板-开头段', '开头句式：围绕社会现象引入话题，明确文章立场，并给出论证方向。', '资料整理', 0, 0, '2026-03-21 09:25:00.000000', '2026-03-21 09:25:00.000000'),
    (2, 2, '大学英语写作模板-结尾段', '结尾句式：总结全文要点，重申核心观点，并给出积极展望。', '资料整理', 0, 0, '2026-03-21 09:25:00.000000', '2026-03-21 09:25:00.000000');

INSERT INTO problem_records (id, user_id, space_id, question_text, ocr_text, standard_answer, is_correct, score, error_type, explanation, knowledge_tags_json, created_at)
VALUES
    (1, 2, 4, '求极限 lim_{x->0} (sin x)/x', 'lim(sinx/x)', '1', 1, 100, 'NONE', '基础极限掌握正确。', '["极限","高数"]', '2026-03-21 10:00:00.000000'),
    (2, 2, 4, '翻译：坚持比天赋更重要', '坚持比天赋更重要', 'Persistence matters more than talent.', 0, 65, 'TRANSLATION', '语序和比较级表达有误。', '["翻译","写作"]', '2026-03-21 10:10:00.000000');

INSERT INTO recite_records (id, user_id, space_id, reference_text, recited_text, accuracy, missing_words_json, wrong_words_json, suggestion, created_at)
VALUES
    (1, 2, 4, 'Persistence matters more than talent.', 'Persistence matters than talent.', 0.82, '["more"]', '[]', '比较级结构需完整。', '2026-03-21 10:20:00.000000');

INSERT INTO wrong_book (id, user_id, space_id, source_type, source_record_id, question_text, wrong_answer, correct_answer, knowledge_tag, priority, note, cleaned_by_ai, clean_confidence, error_count, created_at, updated_at)
VALUES
    (1, 2, 4, 'photo', 2, '翻译：坚持比天赋更重要', 'Persistence is important than talent.', 'Persistence matters more than talent.', '翻译', 4, '比较级结构复盘', 1, 88, 2, '2026-03-21 10:30:00.000000', '2026-03-21 10:35:00.000000');

INSERT INTO knowledge_tags (id, user_id, knowledge_tag, mastery_level, wrong_count, created_at, updated_at)
VALUES
    (1, 2, '翻译', 0.52, 2, '2026-03-21 10:35:00.000000', '2026-03-21 10:35:00.000000'),
    (2, 2, '高数', 0.85, 0, '2026-03-21 10:35:00.000000', '2026-03-21 10:35:00.000000');

INSERT INTO recommendations (id, user_id, space_id, question_text, knowledge_tag, reason, answer_text, priority, created_at)
VALUES
    (1, 2, 4, '翻译：行动胜于空想', '翻译', '你在比较级和主谓结构上有重复错误，建议先做 5 道短句翻译。', 'Action speaks louder than empty thoughts.', 4, '2026-03-21 10:40:00.000000'),
    (2, 2, 4, '翻译：计划需要可执行步骤', '翻译', '建议把抽象表达改成动作表达。', 'A plan needs executable steps.', 3, '2026-03-21 10:42:00.000000');

INSERT INTO assistant_messages (id, user_id, role, content, created_at)
VALUES
    (1, 1, 'user', '今天帮我安排一下考研节奏。', '2026-03-21 11:00:00.000000'),
    (2, 1, 'assistant', '先做政治 40 分钟背诵，再做英语阅读两篇，最后复盘专业课错题。', '2026-03-21 11:00:06.000000');

INSERT INTO study_reports (id, user_id, report_date, week_start, week_end, total_problems, correct_problems, total_recites, avg_recite_accuracy, created_at, updated_at)
VALUES
    (1, 2, '2026-03-21', '2026-03-16', '2026-03-22', 12, 9, 4, 0.84, '2026-03-21 11:10:00.000000', '2026-03-21 11:10:00.000000');

INSERT INTO study_plans (id, user_id, space_id, plan_type, title, start_date, end_date, is_long_term, status, source, created_at, updated_at)
VALUES
    (1, 1, 2, 'REVIEW', '考研英语真题阅读 2 篇', '2026-03-21', '2026-03-21', 0, 'COMPLETED', 'MANUAL', '2026-03-21 08:50:00.000000', '2026-03-21 10:50:00.000000'),
    (2, 1, 2, 'PHOTO', '政治选择题拍题 20 题', '2026-03-21', '2026-03-21', 0, 'PENDING', 'MANUAL', '2026-03-21 08:55:00.000000', '2026-03-21 08:55:00.000000'),
    (3, 2, 4, 'RECITE', '写作模板背诵 15 分钟', '2026-03-21', '2026-03-21', 0, 'PENDING', 'MANUAL', '2026-03-21 09:00:00.000000', '2026-03-21 09:00:00.000000');

SET FOREIGN_KEY_CHECKS = 1;
