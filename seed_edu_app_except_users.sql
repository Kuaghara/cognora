SET NAMES utf8mb4;
USE edu_app;

SET @uid_main := (SELECT id FROM users ORDER BY id DESC LIMIT 1);
SET @uid_alt := (SELECT id FROM users ORDER BY id ASC LIMIT 1);
SET @uid_alt := IFNULL(@uid_alt, @uid_main);

SET FOREIGN_KEY_CHECKS = 0;
TRUNCATE TABLE assistant_messages;
TRUNCATE TABLE knowledge_tags;
TRUNCATE TABLE problem_records;
TRUNCATE TABLE recite_articles;
TRUNCATE TABLE recite_records;
TRUNCATE TABLE recommendations;
TRUNCATE TABLE study_reports;
TRUNCATE TABLE wrong_book;
SET FOREIGN_KEY_CHECKS = 1;

-- 拍题记录
INSERT INTO problem_records (
    user_id, question_text, ocr_text, standard_answer, is_correct, score,
    error_type, explanation, knowledge_tags_json, created_at
) VALUES
(@uid_main,
 '已知一次函数 y = kx + b 经过点(2,5)和(4,9)，求 k 和 b。',
 'y=kx+b 经过(2,5)(4,9) 求k b',
 'k=2, b=1',
 0, 40,
 'CALCULATION',
 '斜率计算方向正确，但代入过程出错，建议先用两点式求 k 再回代求 b。',
 '["一次函数","待定系数法"]',
 NOW(6) - INTERVAL 3 DAY
),
(@uid_main,
 '计算：3/4 + 5/6 = ?',
 '3/4+5/6',
 '19/12',
 0, 60,
 'FORMAT_ERROR',
 '通分正确，但约分写法不规范。结果可写成 1又7/12 或 19/12。',
 '["分数运算"]',
 NOW(6) - INTERVAL 2 DAY
),
(@uid_main,
 '解方程：2(x-3)=10。',
 '2(x-3)=10',
 'x=8',
 1, 100,
 'CORRECT',
 '步骤完整，移项和化简均正确。',
 '["一元一次方程"]',
 NOW(6) - INTERVAL 1 DAY
),
(@uid_alt,
 '计算长方形面积：长 8cm，宽 5cm。',
 '长8 宽5 面积?',
 '40cm²',
 1, 100,
 'CORRECT',
 '公式使用正确。',
 '["几何基础"]',
 NOW(6) - INTERVAL 1 DAY
);

-- 背诵文章
INSERT INTO recite_articles (
    user_id, title, content, source_label, is_builtin, created_at, updated_at
) VALUES
(@uid_main,
 '《春晓》',
 '春眠不觉晓，处处闻啼鸟。夜来风雨声，花落知多少。',
 '内置',
 1,
 NOW(6) - INTERVAL 10 DAY,
 NOW(6) - INTERVAL 10 DAY
),
(@uid_main,
 '《静夜思》',
 '床前明月光，疑是地上霜。举头望明月，低头思故乡。',
 '内置',
 1,
 NOW(6) - INTERVAL 9 DAY,
 NOW(6) - INTERVAL 9 DAY
),
(@uid_main,
 '我的自定义短文',
 '今天我复习了一次函数与分数运算，发现审题和步骤规范同样重要。',
 '自定义',
 0,
 NOW(6) - INTERVAL 2 DAY,
 NOW(6) - INTERVAL 2 DAY
),
(@uid_alt,
 '《登鹳雀楼》',
 '白日依山尽，黄河入海流。欲穷千里目，更上一层楼。',
 '内置',
 1,
 NOW(6) - INTERVAL 8 DAY,
 NOW(6) - INTERVAL 8 DAY
);

-- 背诵记录
INSERT INTO recite_records (
    user_id, reference_text, recited_text, accuracy,
    missing_words_json, wrong_words_json, suggestion, created_at
) VALUES
(@uid_main,
 '春眠不觉晓，处处闻啼鸟。夜来风雨声，花落知多少。',
 '春眠不觉晓，处处闻啼鸟。夜来风雨声，花落知多少。',
 0.98,
 '[]',
 '[]',
 '整体非常流畅，可继续提升停顿节奏。',
 NOW(6) - INTERVAL 2 DAY
),
(@uid_main,
 '床前明月光，疑是地上霜。举头望明月，低头思故乡。',
 '床前明月光，疑是地上霜。举头望明月，低头思故乡。',
 0.95,
 '[]',
 '["疑是"]',
 '个别词语发音可再放慢，注意连读。',
 NOW(6) - INTERVAL 1 DAY
),
(@uid_alt,
 '白日依山尽，黄河入海流。欲穷千里目，更上一层楼。',
 '白日依山尽，黄河入海流。欲穷千里目，更上一层楼。',
 0.96,
 '[]',
 '[]',
 '准确率较高，可尝试更长篇目。',
 NOW(6) - INTERVAL 1 DAY
);

-- 错题本
INSERT INTO wrong_book (
    user_id, source_type, source_record_id, question_text, wrong_answer, correct_answer,
    knowledge_tag, error_count, created_at, updated_at, cleaned_by_ai, clean_confidence, priority, note
) VALUES
(@uid_main,
 'photo', 1,
 '已知一次函数 y = kx + b 经过点(2,5)和(4,9)，求 k 和 b。',
 'k=1, b=3',
 'k=2, b=1',
 '一次函数、待定系数法',
 2,
 NOW(6) - INTERVAL 3 DAY,
 NOW(6) - INTERVAL 1 DAY,
 1, 87, 4,
 '两点求斜率时要先列差再化简'
),
(@uid_main,
 'photo', 2,
 '计算：3/4 + 5/6 = ?',
 '8/10',
 '19/12',
 '分数运算',
 1,
 NOW(6) - INTERVAL 2 DAY,
 NOW(6) - INTERVAL 2 DAY,
 1, 82, 3,
 '通分后分子相加，不要直接分母相加'
),
(@uid_main,
 'recite', 2,
 '《静夜思》关键词背诵检查',
 '“疑是”识别不清',
 '“疑是”应清晰发音',
 '古诗词背诵、发音清晰度',
 1,
 NOW(6) - INTERVAL 1 DAY,
 NOW(6) - INTERVAL 1 DAY,
 0, NULL, 2,
 '慢速朗读后再恢复正常语速'
),
(@uid_alt,
 'photo', 4,
 '计算长方形面积：长 8cm，宽 5cm。',
 '35cm²',
 '40cm²',
 '几何基础',
 1,
 NOW(6) - INTERVAL 1 DAY,
 NOW(6) - INTERVAL 1 DAY,
 0, NULL, 2,
 NULL
);

-- 知识点掌握
INSERT INTO knowledge_tags (
    user_id, knowledge_tag, mastery_level, wrong_count, created_at, updated_at
) VALUES
(@uid_main, '一次函数', 0.55, 3, NOW(6) - INTERVAL 5 DAY, NOW(6) - INTERVAL 1 DAY),
(@uid_main, '待定系数法', 0.58, 2, NOW(6) - INTERVAL 5 DAY, NOW(6) - INTERVAL 1 DAY),
(@uid_main, '分数运算', 0.62, 2, NOW(6) - INTERVAL 4 DAY, NOW(6) - INTERVAL 2 DAY),
(@uid_main, '古诗词背诵', 0.78, 1, NOW(6) - INTERVAL 3 DAY, NOW(6) - INTERVAL 1 DAY),
(@uid_alt, '几何基础', 0.70, 1, NOW(6) - INTERVAL 2 DAY, NOW(6) - INTERVAL 1 DAY);

-- AI 推荐题
INSERT INTO recommendations (
    user_id, question_text, knowledge_tag, reason, priority, created_at
) VALUES
(@uid_main,
 '已知一次函数 y = -x + 6 与 x 轴、y 轴分别交于点 A、B，求三角形 AOB 的面积。',
 '一次函数',
 '该知识点近期错题较多，建议先做坐标与截距结合题。',
 4,
 NOW(6) - INTERVAL 12 HOUR
),
(@uid_main,
 '计算：7/12 + 5/18，并化成最简分数。',
 '分数运算',
 '分数通分与约分仍有波动，建议继续巩固。',
 3,
 NOW(6) - INTERVAL 10 HOUR
),
(@uid_main,
 '请围绕《静夜思》进行 30 秒背诵，重点纠正“疑是地上霜”。',
 '古诗词背诵',
 '发音识别存在轻微误差，建议专项练习。',
 2,
 NOW(6) - INTERVAL 8 HOUR
),
(@uid_alt,
 '长方形与正方形面积混合计算练习 1 题。',
 '几何基础',
 '几何基础需稳固，先练公式代入。',
 2,
 NOW(6) - INTERVAL 6 HOUR
);

-- 周报
INSERT INTO study_reports (
    user_id, report_date, week_start, week_end,
    total_problems, correct_problems, total_recites, avg_recite_accuracy,
    created_at, updated_at
) VALUES
(@uid_main,
 CURDATE(),
 DATE_SUB(CURDATE(), INTERVAL WEEKDAY(CURDATE()) DAY),
 DATE_ADD(DATE_SUB(CURDATE(), INTERVAL WEEKDAY(CURDATE()) DAY), INTERVAL 6 DAY),
 12, 8, 5, 0.946,
 NOW(6), NOW(6)
),
(@uid_alt,
 CURDATE(),
 DATE_SUB(CURDATE(), INTERVAL WEEKDAY(CURDATE()) DAY),
 DATE_ADD(DATE_SUB(CURDATE(), INTERVAL WEEKDAY(CURDATE()) DAY), INTERVAL 6 DAY),
 4, 3, 2, 0.960,
 NOW(6), NOW(6)
);

-- 助教历史（每用户保留少量上下文）
INSERT INTO assistant_messages (user_id, role, content, created_at) VALUES
(@uid_main, 'user', '我想快速复习一次函数，有什么建议？', NOW(6) - INTERVAL 50 MINUTE),
(@uid_main, 'assistant', '先复习斜率、截距和两点式，再做2道基础题。', NOW(6) - INTERVAL 49 MINUTE),
(@uid_main, 'user', '可以给我一道和错题相似的题吗？', NOW(6) - INTERVAL 35 MINUTE),
(@uid_main, 'assistant', '已为你生成一道一次函数同类题，去错题本-AI推荐查看。', NOW(6) - INTERVAL 34 MINUTE),
(@uid_main, 'user', '我还想练习分数运算。', NOW(6) - INTERVAL 20 MINUTE),
(@uid_main, 'assistant', '建议先做异分母加减，再做带分数化简。', NOW(6) - INTERVAL 19 MINUTE),
(@uid_alt, 'user', '帮我安排今天的几何复习。', NOW(6) - INTERVAL 25 MINUTE),
(@uid_alt, 'assistant', '先做面积公式回顾，再做2道应用题。', NOW(6) - INTERVAL 24 MINUTE);
