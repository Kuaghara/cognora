SET NAMES utf8mb4;

-- =========================
-- 1) 基础账号与学习空间
-- =========================
INSERT INTO users (id, username, password_hash, display_name, avatar_key, grade, created_at, updated_at)
VALUES
    (1, 'demo', '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy', '演示同学', 'book', '大二', '2026-03-20 09:00:00', '2026-03-25 09:00:00'),
    (2, 'cet_demo', '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy', '四六级冲刺同学', 'star', '大三', '2026-03-20 09:01:00', '2026-03-25 09:01:00'),
    (3, 'postgrad_demo', '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy', '考研冲刺同学', 'rocket', '大四', '2026-03-20 09:02:00', '2026-03-25 09:02:00'),
    (4, 'guest_demo', '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy', '体验账号', 'leaf', '大一', '2026-03-20 09:03:00', '2026-03-25 09:03:00');

INSERT INTO learning_spaces (id, user_id, name, preset_type, goal, exam_date, is_active, is_deleted, created_at, updated_at)
VALUES
    (101, 1, '自定义学习空间', 'CUSTOM', '建立拍题-错题-背诵闭环', '2026-06-30', 1, 0, '2026-03-20 09:10:00', '2026-03-25 09:10:00'),
    (102, 1, '资料备份空间', 'CUSTOM', '收集资料并完成复盘', '2026-07-31', 0, 0, '2026-03-20 09:11:00', '2026-03-25 09:11:00'),
    (201, 1, '英语四六级冲刺空间', 'CET', 'CET6 稳定 500+', '2026-06-13', 0, 0, '2026-03-20 09:12:00', '2026-03-25 09:12:00'),
    (301, 1, '考研冲刺空间', 'POSTGRAD', '政治 70+ 英语 75+ 专业课 120+', '2026-12-19', 0, 0, '2026-03-20 09:13:00', '2026-03-25 09:13:00'),
    (401, 4, '新生体验空间', 'CUSTOM', '掌握基础学习流程', '2026-09-01', 1, 0, '2026-03-20 09:14:00', '2026-03-25 09:14:00');

INSERT INTO assistant_personas (
    id, user_id, space_id, assistant_name, assistant_avatar_key, assistant_bio, tone, response_style, proactive_plan, created_at, updated_at
)
VALUES
    (1, 1, 101, '学习教练', 'coach', '我会把目标拆成可执行的小步骤，并持续追踪完成情况。', '务实', '步骤清晰', 1, '2026-03-20 09:20:00', '2026-03-25 09:20:00'),
    (2, 1, 102, '资料助理', 'book', '我负责整理资料与待办，帮助你在演示时快速定位内容。', '简洁', '条理清晰', 1, '2026-03-20 09:21:00', '2026-03-25 09:21:00'),
    (3, 1, 201, '四六级教练', 'coach', '我会围绕听力、阅读、写作进行阶段冲刺安排。', '鼓励', '高频提醒', 1, '2026-03-20 09:22:00', '2026-03-25 09:22:00'),
    (4, 1, 301, '考研教练', 'coach', '我会按政治、英语、专业课三线推进并动态调参。', '务实', '结果导向', 1, '2026-03-20 09:23:00', '2026-03-25 09:23:00'),
    (5, 4, 401, '入门助教', 'book', '我会帮助你从计划、执行、复盘三步形成稳定节奏。', '温和', '短句直达', 1, '2026-03-20 09:24:00', '2026-03-25 09:24:00');

INSERT INTO space_workspace_configs (id, user_id, space_id, secondary_features_json, created_at, updated_at)
VALUES
    (1, 1, 101, '["photo_solve","recite_image_check","wrongbook_quick","common_resource_list","common_study_calendar"]', '2026-03-20 09:30:00', '2026-03-25 09:30:00'),
    (2, 1, 102, '["photo_solve","wrongbook_quick","common_resource_list"]', '2026-03-20 09:31:00', '2026-03-25 09:31:00'),
    (3, 1, 201, '["cet_vocab_challenge","cet_listening_timer","cet_writing_templates","cet_reading_timer","common_resource_list"]', '2026-03-20 09:32:00', '2026-03-25 09:32:00'),
    (4, 1, 301, '["postgrad_past_exam_checkin","postgrad_major_progress","postgrad_school_card","postgrad_politics_checklist","common_resource_list"]', '2026-03-20 09:33:00', '2026-03-25 09:33:00'),
    (5, 4, 401, '["photo_solve","recite_image_check","common_resource_list"]', '2026-03-20 09:34:00', '2026-03-25 09:34:00');

-- =========================
-- 2) 五个小功能持久化初始数据
-- =========================
INSERT INTO space_feature_data (id, user_id, space_id, feature_code, payload_json, created_at, updated_at)
VALUES
    (
        1, 1, 101, 'common_resource_list',
        '[{"id":1,"title":"全国大学英语四、六级考试报名网","category":"官方入口","source":"教育部教育考试院","link":"https://cet-kw.neea.edu.cn/","note":"首页","reviewed":true},{"id":2,"title":"2025下半年全国大学英语四、六级考试（CET）考生须知","category":"官方公告","source":"教育部教育考试院","link":"https://resource.neea.edu.cn/project/CET/News/CandidateNotice-CET.pdf?v=251.0","note":"PDF","reviewed":true},{"id":3,"title":"2026年全国硕士研究生招生考试报名公告","category":"官方公告","source":"中国研究生招生信息网","link":"https://yz.chsi.com.cn/kyzx/other/202509/20250930/2293435905.html","note":"研招网","reviewed":true}]',
        '2026-03-20 09:40:00', '2026-03-25 09:40:00'
    ),
    (
        2, 1, 201, 'cet_writing_templates',
        '[{"id":1,"title":"观点对比型","scenario":"校园与社会类话题","structureHint":"现象引入-双方观点-个人立场-行动建议","keySentence":"From my perspective, a balanced solution works best in the long run.","favorite":true,"practiced":true},{"id":2,"title":"问题解决型","scenario":"学习效率与压力管理","structureHint":"问题界定-原因分析-三点对策-总结呼应","keySentence":"To tackle this issue, it is essential to combine awareness with consistent action.","favorite":true,"practiced":false},{"id":3,"title":"图表描述型","scenario":"数据变化趋势描述","structureHint":"总体趋势-关键拐点-原因解释-启示建议","keySentence":"The chart indicates a steady growth followed by a slight decline.","favorite":false,"practiced":false}]',
        '2026-03-20 09:41:00', '2026-03-25 09:41:00'
    ),
    (
        3, 1, 301, 'postgrad_school_card',
        '{"targetSchool":"华东师范大学","targetMajor":"教育技术学","examSubjects":"政治、英语一、教育综合、专业课二","scoreGoal":"总分380；政治70；英语75；专业课120+","schedule":"3-6月基础；7-9月强化；10-12月冲刺","lastUpdated":"2026-03-25 09:42"}',
        '2026-03-20 09:42:00', '2026-03-25 09:42:00'
    ),
    (
        4, 1, 301, 'postgrad_past_exam_checkin',
        '[{"year":2026,"completed":false,"totalSets":1,"secondRoundDone":false,"wrongReviewDone":false},{"year":2025,"completed":true,"totalSets":2,"secondRoundDone":true,"wrongReviewDone":true},{"year":2024,"completed":true,"totalSets":2,"secondRoundDone":true,"wrongReviewDone":true},{"year":2023,"completed":false,"totalSets":1,"secondRoundDone":false,"wrongReviewDone":false},{"year":2022,"completed":false,"totalSets":0,"secondRoundDone":false,"wrongReviewDone":false}]',
        '2026-03-20 09:43:00', '2026-03-25 09:43:00'
    ),
    (
        5, 1, 301, 'postgrad_politics_checklist',
        '[{"id":1,"module":"马原","title":"辩证法三大规律","completed":true},{"id":2,"module":"马原","title":"认识论核心概念","completed":false},{"id":3,"module":"毛中特","title":"新发展理念与高质量发展","completed":true},{"id":4,"module":"毛中特","title":"中国式现代化关键表述","completed":false},{"id":5,"module":"史纲","title":"近代史关键时间线","completed":false},{"id":6,"module":"思修法基","title":"公民道德与法治观念","completed":true},{"id":7,"module":"时政","title":"近12个月重大时政事件","completed":false}]',
        '2026-03-20 09:44:00', '2026-03-25 09:44:00'
    ),
    (
        6, 1, 201, 'common_resource_list',
        '[{"id":11,"title":"全国大学英语四、六级考试报名网","category":"官方","source":"教育部教育考试院","link":"https://cet-kw.neea.edu.cn/","note":"报名入口","reviewed":true},{"id":12,"title":"2026年上半年考试时间","category":"官方","source":"全国大学英语四、六级考试报名网","link":"https://cet-kw.neea.edu.cn/","note":"笔试:6-13","reviewed":true},{"id":13,"title":"中国教育考试网","category":"官方","source":"教育部教育考试院","link":"https://www.neea.edu.cn","note":"成绩与公告","reviewed":true}]',
        '2026-03-20 09:45:00', '2026-03-25 09:45:00'
    );

-- =========================
-- 3) 中文资料库（真实来源 + 批量扩展）
-- =========================
INSERT INTO space_curated_content (id, space_id, category, title, summary, content, tags_json, sort_order, is_enabled, updated_at)
VALUES
    (1, 201, '官方公告', '2025下半年全国大学英语四、六级考试（CET）考生须知', '来源：教育部教育考试院（PDF）', 'https://resource.neea.edu.cn/project/CET/News/CandidateNotice-CET.pdf?v=251.0', '["CET","官方","公告"]', 10, 1, '2026-03-27 10:00:00'),
    (2, 201, '官方公告', '2026年上半年考试时间', '来源：全国大学英语四、六级考试报名网', 'https://cet-kw.neea.edu.cn/', '["CET","官方","时间"]', 20, 1, '2026-03-27 10:00:00'),
    (3, 201, '官方公告', '2026年上半年考试报名提示', '来源：全国大学英语四、六级考试报名网', 'https://cet-kw.neea.edu.cn/', '["CET","官方","报名"]', 30, 1, '2026-03-27 10:00:00'),
    (4, 201, '官方入口', '全国大学英语四、六级考试报名网', '来源：教育部教育考试院', 'https://cet-kw.neea.edu.cn/', '["CET","官方","入口"]', 40, 1, '2026-03-27 10:00:00'),
    (5, 201, '官方入口', '中国教育考试网', '来源：教育部教育考试院', 'https://www.neea.edu.cn', '["考试","官方","入口"]', 50, 1, '2026-03-27 10:00:00'),
    (6, 301, '官方公告', '2026年全国硕士研究生招生考试报名公告', '来源：中国研究生招生信息网', 'https://yz.chsi.com.cn/kyzx/other/202509/20250930/2293435905.html', '["考研","研招网","公告"]', 60, 1, '2026-03-27 10:00:00'),
    (7, 301, '官方公告', '2026年全国硕士研究生招生考试考生进入复试的初试成绩基本要求', '来源：中国研究生招生信息网（附件）', 'https://yz.chsi.com.cn/news/file.do?attach=true&hist=false&id=2293449092&method=downFile', '["考研","复试","分数线"]', 70, 1, '2026-03-27 10:00:00'),
    (8, 301, '官方公告', '教育部部署2026年全国硕士研究生考试招生工作', '来源：教育部', 'https://www.moe.gov.cn/jyb_xwfb/gzdt_gzdt/s5987/202509/t20250924_1414763.html', '["考研","教育部","公告"]', 80, 1, '2026-03-27 10:00:00'),
    (9, 301, '官方公告', '教育部部署2025年全国硕士研究生招生复试录取工作', '来源：教育部', 'https://www.moe.gov.cn/jyb_xwfb/gzdt_gzdt/s5987/202502/t20250224_1180237.html', '["考研","教育部","复试"]', 90, 1, '2026-03-27 10:00:00'),
    (10, 301, '官方公告', '教育部关于印发《2025年全国硕士研究生招生工作管理规定》的通知', '来源：教育部', 'https://www.moe.gov.cn/srcsite/A15/moe_778/s3261/202410/t20241008_1156243.html', '["考研","教育部","管理规定"]', 100, 1, '2026-03-27 10:00:00'),
    (11, 301, '省级公告', '青海省2026年全国硕士研究生招生考试网上确认公告', '来源：青海省教育招生考试院（研招网转载）', 'https://yz.chsi.com.cn/kyzx/kydt/202510/20251028/2293438840.html', '["考研","网上确认","青海"]', 110, 1, '2026-03-27 10:00:00'),
    (12, 301, '省级公告', '福建省2026年全国硕士研究生招生考试（初试）网上确认公告', '来源：福建省教育考试院（研招网转载）', 'https://yz.chsi.com.cn/kyzx/kydt/202510/20251023/2293440062.html', '["考研","网上确认","福建"]', 120, 1, '2026-03-27 10:00:00'),
    (13, 301, '省级公告', '甘肃省2026年全国硕士研究生招生考试报名信息网上确认公告 （第三号）', '来源：甘肃省教育考试院（研招网转载）', 'https://yz.chsi.com.cn/kyzx/kydt/202510/20251027/2293438669.html', '["考研","网上确认","甘肃"]', 130, 1, '2026-03-27 10:00:00'),
    (14, 301, '省级公告', '湖北省2026年全国硕士研究生招生考试报名须知', '来源：湖北省教育考试院（研招网转载）', 'https://yz.chsi.com.cn/kyzx/kydt/202510/20251009/2293437094.html', '["考研","报名","湖北"]', 140, 1, '2026-03-27 10:00:00'),
    (15, 301, '省级公告', '北京市2026年全国硕士研究生招生考试网上报名公告', '来源：北京教育考试院（研招网转载）', 'https://yz.chsi.com.cn/kyzx/kydt/202510/20251009/2293435324.html', '["考研","报名","北京"]', 150, 1, '2026-03-27 10:00:00'),
    (16, 301, '省级公告', '辽宁省2026年全国硕士研究生招生考试网报公告', '来源：辽宁省高中等教育招生考试委员会办公室（研招网转载）', 'https://yz.chsi.com.cn/kyzx/kydt/202510/20251009/2293437543.html', '["考研","网报","辽宁"]', 160, 1, '2026-03-27 10:00:00'),
    (17, 301, '省级公告', '四川省2026年全国硕士研究生招生考试报名信息网上确认公告', '来源：四川省教育考试院（研招网转载）', 'https://yz.chsi.com.cn/kyzx/kydt/202510/20251028/2293438836.html', '["考研","网上确认","四川"]', 170, 1, '2026-03-27 10:00:00'),
    (18, 301, '省级公告', '内蒙古自治区2026年全国硕士研究生招生考试网上确认公告', '来源：内蒙古自治区教育招生考试中心（研招网转载）', 'https://yz.chsi.com.cn/kyzx/kydt/202510/20251029/2293438919.html', '["考研","网上确认","内蒙古"]', 180, 1, '2026-03-27 10:00:00'),
    (19, 301, '省级公告', '山西省2026年全国硕士研究生招生考试网上确认公告', '来源：山西省招生考试管理中心（研招网转载）', 'https://yz.chsi.com.cn/kyzx/kydt/202510/20251028/2293438809.html', '["考研","网上确认","山西"]', 190, 1, '2026-03-27 10:00:00'),
    (20, 301, '省级公告', '安徽省2026年全国硕士研究生招生考试网上报名公告', '来源：安徽省教育招生考试院（研招网转载）', 'https://yz.chsi.com.cn/kyzx/kydt/202510/20251009/2293437541.html', '["考研","报名","安徽"]', 200, 1, '2026-03-27 10:00:00');

-- 构造序列表：1..1000
DROP TEMPORARY TABLE IF EXISTS tmp_seq_1_1000;
CREATE TEMPORARY TABLE tmp_seq_1_1000 (n INT PRIMARY KEY);
INSERT INTO tmp_seq_1_1000 (n)
SELECT d0.n + d1.n * 10 + d2.n * 100 + 1
FROM (SELECT 0 AS n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4 UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9) d0
         CROSS JOIN (SELECT 0 AS n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4 UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9) d1
         CROSS JOIN (SELECT 0 AS n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4 UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9) d2
WHERE d0.n + d1.n * 10 + d2.n * 100 + 1 <= 1000;

-- 不再插入批量占位资料，避免资料库出现重复模板卡片

-- =========================
-- 4) 批量业务数据（高仿真实演示版）
-- =========================

-- 4.1 拍题记录：720 条（demo 用户 * 3 空间 * 240）
INSERT INTO problem_records (
    id, user_id, space_id, question_text, ocr_text, standard_answer, is_correct, score, error_type, explanation, knowledge_tags_json, created_at
)
SELECT
    200000 + u.slot * 1000 + s.n AS id,
    u.user_id,
    u.space_id,
    CASE u.preset
        WHEN 'CUSTOM' THEN
            CASE MOD(s.n, 8)
                WHEN 0 THEN '信息提取：根据“2026年上半年考试时间”，写出笔试日期与口语考试日期。'
                WHEN 1 THEN '信息提取：根据“2026年上半年考试报名提示”，报名未开始前考生可先做哪些操作？'
                WHEN 2 THEN '信息提取：根据“2025下半年全国大学英语四、六级考试（CET）考生须知”，CET6报考资格分数线是多少？'
                WHEN 3 THEN '信息提取：根据“2025下半年全国大学英语四、六级考试（CET）考生须知”，成绩计划于何时发布？'
                WHEN 4 THEN '信息提取：根据“2025下半年全国大学英语四、六级考试（CET）考生须知”，报名成功后何时可下载准考证？'
                WHEN 5 THEN '信息提取：根据“2026年全国硕士研究生招生考试报名公告”，网上报名时间区间是什么？'
                WHEN 6 THEN '数据核对：根据“2026年全国硕士研究生招生考试考生进入复试的初试成绩基本要求”，写出哲学[01]A类总分和单科要求。'
                ELSE '数据核对：根据“2026年全国硕士研究生招生考试考生进入复试的初试成绩基本要求”，写出教育[0451]A类总分和单科要求。'
                END
        WHEN 'CET' THEN
            CASE MOD(s.n, 8)
                WHEN 0 THEN 'CET公告题：2026年上半年笔试日期是哪一天？'
                WHEN 1 THEN 'CET公告题：2026年上半年口语考试中 CET4 与 CET6 日期分别是什么？'
                WHEN 2 THEN 'CET公告题：“2026年上半年考试报名提示”中，报名后应在多少小时内完成缴费？'
                WHEN 3 THEN 'CET公告题：报考 CET6 时，CET4 成绩要求是多少分及以上？'
                WHEN 4 THEN 'CET公告题：成绩发布时间与最终通知发布平台分别是什么？'
                WHEN 5 THEN 'CET公告题：考生须知中提及的报名网站域名是什么？'
                WHEN 6 THEN 'CET公告题：电子成绩报告单与纸质成绩报告单效力关系如何表述？'
                ELSE 'CET公告题：不可抗力导致无法正常考试时，费用处理原则是什么？'
                END
        ELSE
            CASE MOD(s.n, 8)
                WHEN 0 THEN '考研公告题：“2026年全国硕士研究生招生考试报名公告”中网上报名时间是什么？'
                WHEN 1 THEN '考研公告题：“2026年全国硕士研究生招生考试报名公告”中，网上确认由哪一级机构组织？'
                WHEN 2 THEN '分数线题：哲学[01]A类总分、单科（满分=100）和单科（满分>100）分别是多少？'
                WHEN 3 THEN '分数线题：经济学[02]A类总分、单科（满分=100）和单科（满分>100）分别是多少？'
                WHEN 4 THEN '分数线题：教育[0451]A类总分、单科（满分=100）和单科（满分>100）分别是多少？'
                WHEN 5 THEN '公告识别题：“教育部部署2026年全国硕士研究生考试招生工作”发布于哪个官网？'
                WHEN 6 THEN '公告识别题：请写出“北京市2026年全国硕士研究生招生考试网上报名公告”的省份与公告类型。'
                ELSE '公告识别题：请写出“四川省2026年全国硕士研究生招生考试报名信息网上确认公告”的省份与公告类型。'
                END
        END AS question_text,
    CASE u.preset
        WHEN 'CUSTOM' THEN CONCAT('OCR识别片段：', '官方公告标题、日期、分数阈值和网站域名。')
        WHEN 'CET' THEN CONCAT('OCR识别片段：', 'CET考试时间、报名提示、成绩与退费条款。')
        ELSE CONCAT('OCR识别片段：', '考研报名公告、国家线表格、省级网报与网上确认公告。')
        END AS ocr_text,
    CASE u.preset
        WHEN 'CUSTOM' THEN '标准答案：按“来源标题-原文关键词-结论”作答，只写公告原文信息。'
        WHEN 'CET' THEN '标准答案：先写公告来源，再给时间/分数/规则原文要点，不增加推测信息。'
        ELSE '标准答案：先写公告标题，再抄录对应数字或规则，保持与原文一致。'
        END AS standard_answer,
    IF(MOD(s.n, 5) IN (0, 1), 1, 0) AS is_correct,
    CASE
        WHEN MOD(s.n, 5) IN (0, 1) THEN 82 + MOD(s.n, 17)
        ELSE 56 + MOD(s.n, 24)
        END AS score,
    CASE MOD(s.n, 6)
        WHEN 0 THEN 'CONCEPT'
        WHEN 1 THEN 'CALCULATION'
        WHEN 2 THEN 'READING'
        WHEN 3 THEN 'LOGIC'
        WHEN 4 THEN 'LANGUAGE'
        ELSE 'CARELESS'
        END AS error_type,
    CONCAT(
            '错因解析：',
            CASE MOD(s.n, 4)
                WHEN 0 THEN '审题不完整'
                WHEN 1 THEN '证据句定位偏差'
                WHEN 2 THEN '关键术语理解不准'
                ELSE '步骤衔接缺失'
                END,
            '。建议按“题型-错因-改进行动”三栏复盘。'
    ) AS explanation,
    CASE u.preset
        WHEN 'CUSTOM' THEN CONCAT('["官方公告提取","时间信息定位","数据核对"]')
        WHEN 'CET' THEN CONCAT('["CET公告","报名流程","成绩规则"]')
        ELSE CONCAT('["考研公告","国家线","网上确认"]')
        END AS knowledge_tags_json,
    TIMESTAMP('2026-03-21 07:00:00')
        + INTERVAL (CASE MOD(s.n, 14) WHEN 0 THEN 0 WHEN 1 THEN 1 WHEN 2 THEN 2 WHEN 3 THEN 2 WHEN 4 THEN 2 WHEN 5 THEN 3 WHEN 6 THEN 3 WHEN 7 THEN 3 WHEN 8 THEN 4 WHEN 9 THEN 4 WHEN 10 THEN 4 WHEN 11 THEN 5 WHEN 12 THEN 5 ELSE 6 END) DAY
        + INTERVAL (u.slot * 300 + s.n) MINUTE AS created_at
FROM (
         SELECT 1 AS slot, 1 AS user_id, 101 AS space_id, 'CUSTOM' AS preset
         UNION ALL SELECT 2, 1, 201, 'CET'
         UNION ALL SELECT 3, 1, 301, 'POSTGRAD'
     ) u
         JOIN tmp_seq_1_1000 s ON s.n <= 240;

-- 4.2 背诵记录：180 条（demo 用户 * 3 空间 * 60）
INSERT INTO recite_records (
    id, user_id, space_id, reference_text, recited_text, accuracy, missing_words_json, wrong_words_json, suggestion, created_at
)
SELECT
    300000 + u.slot * 1000 + s.n AS id,
    u.user_id,
    u.space_id,
    CASE u.preset
        WHEN 'CUSTOM' THEN CONCAT(
                '第', LPAD(s.n, 3, '0'), '条｜参考文本：',
                CASE MOD(s.n, 10)
                    WHEN 0 THEN '请口述“2026年上半年考试时间”的笔试与口语日期。'
                    WHEN 1 THEN '请口述“2026年上半年考试报名提示”的两条关键提醒。'
                    WHEN 2 THEN '请口述“2025下半年全国大学英语四、六级考试（CET）考生须知”中 CET6 报考资格条件。'
                    WHEN 3 THEN '请口述“2025下半年全国大学英语四、六级考试（CET）考生须知”中的成绩发布时间。'
                    WHEN 4 THEN '请口述“2026年全国硕士研究生招生考试报名公告”的网上报名时间。'
                    WHEN 5 THEN '请口述“2026年全国硕士研究生招生考试报名公告”中网上确认的组织方式。'
                    WHEN 6 THEN '请口述“2026年全国硕士研究生招生考试考生进入复试的初试成绩基本要求”里哲学[01]A类分数。'
                    WHEN 7 THEN '请口述“2026年全国硕士研究生招生考试考生进入复试的初试成绩基本要求”里经济学[02]A类分数。'
                    WHEN 8 THEN '请口述“2026年全国硕士研究生招生考试考生进入复试的初试成绩基本要求”里教育[0451]A类分数。'
                    ELSE '请口述“教育部部署2026年全国硕士研究生考试招生工作”标题并说明来源网站。'
                END
            )
        WHEN 'CET' THEN CONCAT(
                '第', LPAD(s.n, 3, '0'), '条｜参考文本：',
                CASE MOD(s.n, 10)
                    WHEN 0 THEN '请口述“2026年上半年考试时间”中的笔试日期。'
                    WHEN 1 THEN '请口述“2026年上半年考试时间”中 CET4/CET6 口语日期。'
                    WHEN 2 THEN '请口述“2026年上半年考试报名提示”中的缴费时限。'
                    WHEN 3 THEN '请口述“2025下半年全国大学英语四、六级考试（CET）考生须知”中的 CET6 报考分数线。'
                    WHEN 4 THEN '请口述“2025下半年全国大学英语四、六级考试（CET）考生须知”中的成绩发布说明。'
                    WHEN 5 THEN '请口述“2025下半年全国大学英语四、六级考试（CET）考生须知”中的电子成绩报告单说明。'
                    WHEN 6 THEN '请口述“2025下半年全国大学英语四、六级考试（CET）考生须知”中的退费原则。'
                    WHEN 7 THEN '请口述“全国大学英语四、六级考试报名网”首页可见的报名提示要点。'
                    WHEN 8 THEN '请口述“中国教育考试网”在 CET 场景中的用途。'
                    ELSE '请口述“2025下半年全国大学英语四、六级考试（CET）考生须知”中的准考证下载时间表述。'
                END
            )
        ELSE CONCAT(
                '第', LPAD(s.n, 3, '0'), '条｜参考文本：',
                CASE MOD(s.n, 10)
                    WHEN 0 THEN '请口述“2026年全国硕士研究生招生考试报名公告”中的网上报名时间。'
                    WHEN 1 THEN '请口述“2026年全国硕士研究生招生考试报名公告”中网上确认组织方式。'
                    WHEN 2 THEN '请口述“2026年全国硕士研究生招生考试考生进入复试的初试成绩基本要求”里哲学[01]A类分数。'
                    WHEN 3 THEN '请口述“2026年全国硕士研究生招生考试考生进入复试的初试成绩基本要求”里经济学[02]A类分数。'
                    WHEN 4 THEN '请口述“2026年全国硕士研究生招生考试考生进入复试的初试成绩基本要求”里教育[0451]A类分数。'
                    WHEN 5 THEN '请口述“教育部部署2026年全国硕士研究生考试招生工作”标题与来源。'
                    WHEN 6 THEN '请口述“教育部部署2025年全国硕士研究生招生复试录取工作”标题与来源。'
                    WHEN 7 THEN '请口述“北京市2026年全国硕士研究生招生考试网上报名公告”标题关键信息。'
                    WHEN 8 THEN '请口述“四川省2026年全国硕士研究生招生考试报名信息网上确认公告”标题关键信息。'
                    ELSE '请口述“内蒙古自治区2026年全国硕士研究生招生考试网上确认公告”标题关键信息。'
                END
            )
        END AS reference_text,
    CASE u.preset
        WHEN 'CUSTOM' THEN CONCAT(
                '复述记录：',
                CASE MOD(s.n, 6)
                    WHEN 0 THEN '结构完整，但“明日首任务”不够明确。'
                    WHEN 1 THEN '能说清过程，但错因分类仍较粗。'
                    WHEN 2 THEN '执行细节较好，复盘深度不足。'
                    WHEN 3 THEN '目标清晰，但时间估算偏保守。'
                    WHEN 4 THEN '复盘有依据，但改进行动不够量化。'
                    ELSE '表达流畅，建议补充可验证结果指标。'
                END
            )
        WHEN 'CET' THEN CONCAT(
                '复述记录：',
                CASE MOD(s.n, 6)
                    WHEN 0 THEN '内容完整，连接词使用偏单一。'
                    WHEN 1 THEN '观点明确，但例证句支撑不足。'
                    WHEN 2 THEN '语法基本正确，时态稳定性待加强。'
                    WHEN 3 THEN '段落衔接自然，词汇层次可提升。'
                    WHEN 4 THEN '表达清晰，建议加入更地道搭配。'
                    ELSE '逻辑较好，结尾总结略显仓促。'
                END
            )
        ELSE CONCAT(
                '复述记录：',
                CASE MOD(s.n, 6)
                    WHEN 0 THEN '理论点准确，但材料映射不够具体。'
                    WHEN 1 THEN '论证链条完整，结论回扣题干不足。'
                    WHEN 2 THEN '主线清晰，但术语表述不够规范。'
                    WHEN 3 THEN '结构合理，案例支撑偏弱。'
                    WHEN 4 THEN '表达较稳，需增强逻辑过渡。'
                    ELSE '答题框架明确，建议强化关键句记忆。'
                END
            )
        END AS recited_text,
    ROUND(72 + MOD(s.n, 23) + u.user_id * 0.2, 2) AS accuracy,
    CASE
        WHEN MOD(s.n, 4) = 0 THEN '["逻辑连接词","核心概念词"]'
        WHEN MOD(s.n, 4) = 1 THEN '["主题句","结论句"]'
        WHEN MOD(s.n, 4) = 2 THEN '["证据句","转折句"]'
        ELSE '[]'
        END AS missing_words_json,
    CASE
        WHEN MOD(s.n, 5) = 0 THEN '["时态","冠词"]'
        WHEN MOD(s.n, 5) = 1 THEN '["主谓一致"]'
        WHEN MOD(s.n, 5) = 2 THEN '["术语表达"]'
        ELSE '[]'
        END AS wrong_words_json,
    CASE u.preset
        WHEN 'CUSTOM' THEN '建议：复述前先写3个关键词，结尾必须落到“下一步动作”。'
        WHEN 'CET' THEN '建议：先分句跟读再整段输出，优先修正连接词与时态一致性。'
        ELSE '建议：先固定答题框架，再补材料论证，最后回扣题干关键词。'
        END AS suggestion,
    TIMESTAMP('2026-03-21 07:30:00')
        + INTERVAL (CASE MOD(s.n, 14) WHEN 0 THEN 0 WHEN 1 THEN 1 WHEN 2 THEN 2 WHEN 3 THEN 2 WHEN 4 THEN 2 WHEN 5 THEN 3 WHEN 6 THEN 3 WHEN 7 THEN 3 WHEN 8 THEN 4 WHEN 9 THEN 4 WHEN 10 THEN 4 WHEN 11 THEN 5 WHEN 12 THEN 5 ELSE 6 END) DAY
        + INTERVAL (u.slot * 220 + s.n) MINUTE AS created_at
FROM (
         SELECT 1 AS slot, 1 AS user_id, 101 AS space_id, 'CUSTOM' AS preset
         UNION ALL SELECT 2, 1, 201, 'CET'
         UNION ALL SELECT 3, 1, 301, 'POSTGRAD'
     ) u
         JOIN tmp_seq_1_1000 s ON s.n <= 60;

-- 4.3 背诵素材：72 条（demo 用户 * 3 类型 * 24）
INSERT INTO recite_articles (
    id, user_id, space_id, title, content, source_label, is_builtin, is_deleted, created_at, updated_at
)
VALUES
    (
        401201,
        1,
        201,
        '六级写作高频表达口述训练',
        'With the rapid development of digital learning platforms, college students are expected to manage information more efficiently than before. In my view, improving language ability does not depend on memorizing isolated words alone, but on repeated practice in reading, listening, translation, and writing. If learners can combine weekly review with timed exercises, they are more likely to build a stable sense of language and perform calmly in the CET-6 examination.',
        '默认文章',
        0,
        0,
        '2026-03-21 08:20:00',
        '2026-03-25 09:20:00'
    ),
    (
        401301,
        1,
        301,
        '考研英语长难句口述训练',
        'Scientific inquiry is rarely a straight path, because researchers often have to revise earlier assumptions when new evidence appears. What matters is not whether every attempt succeeds at once, but whether the learner can summarize mistakes, retain valid methods, and continue the task with a clearer framework. For postgraduate preparation, this ability to reflect, reorganize knowledge, and return to practice steadily is often more important than short-term intensity.',
        '默认文章',
        0,
        0,
        '2026-03-21 08:40:00',
        '2026-03-25 09:40:00'
    );

-- 4.4 错题本：真实演示错题数据
DELETE FROM wrong_book WHERE user_id = 1;

INSERT INTO wrong_book (
    id, user_id, space_id, source_type, source_record_id, question_text, wrong_answer, correct_answer, knowledge_tag, priority, note, cleaned_by_ai, clean_confidence, error_count, created_at, updated_at
)
VALUES
    (501001, 1, 101, 'photo', 201001, '已知函数 f(x)=xlnx，求其在 x=e 处的二阶导数。', '把二阶导直接记成 1。', '先求一阶导，再求二阶导，可得在 x=e 处的二阶导数为 1/e。', '高数-导数', 4, '复盘“求导顺序”和常见二阶导错误。', 1, 91, 2, '2026-03-21 08:15:00', '2026-03-26 21:10:00'),
    (501002, 1, 101, 'photo', 201002, '极限 lim(x→0) (sinx-x)/x^3 的结果是多少？', '直接代入后认为极限为 0。', '使用泰勒展开：sinx=x-x^3/6+o(x^3)，所以极限为 -1/6。', '高数-极限', 4, '重新整理泰勒展开在极限中的使用模板。', 1, 88, 3, '2026-03-21 09:10:00', '2026-03-26 22:05:00'),
    (501003, 1, 101, 'photo', 201003, '矩阵 A 可逆的一个充要条件是什么？', '只说“不是零矩阵就可逆”。', '常见充要条件是 det(A)≠0，等价于矩阵满秩。', '线代-矩阵可逆', 3, '把“可逆矩阵等价条件”做成一页速记。', 0, NULL, 2, '2026-03-22 10:00:00', '2026-03-27 09:30:00'),
    (501004, 1, 101, 'photo', 201004, '前序遍历为 ABDCE，中序遍历为 DBAEC，求后序遍历。', '误写为 DBCEA。', '先还原二叉树结构，正确的后序遍历为 DBECA。', '数据结构-二叉树遍历', 2, '先画树再按左右根顺序复核。', 1, 82, 1, '2026-03-22 11:20:00', '2026-03-25 20:00:00'),
    (501005, 1, 101, 'photo', 201005, '阅读句子：The data, once verified, are ready for publication. 其中 once verified 的成分是什么？', '把 once verified 误判为主句谓语。', 'once verified 是过去分词短语作状语，表示“数据一旦被核实”。', '英语-非谓语', 2, '长难句先找主干，再识别插入状语。', 0, NULL, 2, '2026-03-22 14:40:00', '2026-03-27 08:10:00'),
    (501006, 1, 101, 'photo', 201006, '栈和队列的核心区别是什么？', '认为两者都是先进先出。', '栈是后进先出，队列是先进先出；插入和删除位置不同。', '数据结构-线性表', 2, '对照 push/pop 与 enqueue/dequeue 图示复盘。', 0, NULL, 1, '2026-03-23 08:20:00', '2026-03-27 09:50:00'),
    (501007, 1, 101, 'photo', 201007, '集合 A={1,2,3} 的非空子集有多少个？', '只写成 3 个。', '长度为 3 的集合共有 2^3=8 个子集，去掉空集后为 7 个。', '离散数学-集合', 1, '复习“子集个数=2^n”这个基础结论。', 0, NULL, 1, '2026-03-23 10:10:00', '2026-03-25 18:00:00'),
    (501008, 1, 101, 'photo', 201008, '英语写作中 It is ... that ... 句型的主要作用是什么？', '把它当成普通主系表句型。', '该句型常用于强调句，突出时间、地点、人物或内容。', '英语-写作句型', 1, '整理强调句与倒装句的对比卡片。', 0, NULL, 1, '2026-03-24 15:00:00', '2026-03-27 10:20:00'),

    (501101, 1, 201, 'photo', 202101, '六级翻译：随着线上协作工具的普及，团队沟通效率明显提升。', 'With the popular of online tools, team communication become more better.', 'With the widespread use of online collaboration tools, team communication efficiency has improved significantly.', '六级-翻译', 4, '改正词性误用和比较级错误。', 1, 90, 3, '2026-03-21 08:40:00', '2026-03-26 20:40:00'),
    (501102, 1, 201, 'photo', 202102, '词汇辨析：affect 与 effect 的常见区别是什么？', '认为两个词都只能作名词。', 'affect 常作动词“影响”，effect 常作名词“结果、影响”。', '六级-词汇辨析', 3, '补一组近形词辨析练习。', 0, NULL, 2, '2026-03-21 09:20:00', '2026-03-27 07:50:00'),
    (501103, 1, 201, 'photo', 202103, '阅读题中 infer the author''s attitude 最常考查什么能力？', '只按字面找原句，不结合全文语气。', '重点考查对作者态度和隐含倾向的判断，需要综合上下文。', '六级-阅读推断', 3, '整理常见态度词并标注语气。', 0, NULL, 2, '2026-03-22 08:50:00', '2026-03-27 11:00:00'),
    (501104, 1, 201, 'photo', 202104, '六级写作图表作文首段应包含哪些信息？', '只写观点，没有概述图表趋势。', '首段应交代图表主题并概述整体趋势，再在后文展开。', '六级-写作结构', 2, '首段固定成“主题 + 趋势”两句。', 1, 84, 1, '2026-03-22 11:10:00', '2026-03-25 21:30:00'),
    (501105, 1, 201, 'photo', 202105, '句子 Not until the deadline did he submit the report. 为什么用了 did？', '忽略了 not until 置前导致的倒装。', 'not until 置于句首时主句需部分倒装，因此要借助助动词 did。', '六级-语法倒装', 2, '集中复习否定副词置前的倒装句。', 0, NULL, 1, '2026-03-23 09:30:00', '2026-03-26 18:40:00'),
    (501106, 1, 201, 'photo', 202106, '听力场景题中 What does the man imply? 通常应如何判断？', '只看最后一句，不结合上下文。', '应结合上下文、语气和转折词判断说话者真实态度。', '六级-听力推断', 2, '听力错题复盘时重点记录转折后信息。', 0, NULL, 1, '2026-03-24 08:10:00', '2026-03-27 12:00:00'),
    (501107, 1, 201, 'photo', 202107, '写作中“随着……的发展”的自然英文表达是什么？', '机械写成 As the development of ...', '更自然的表达是 With the development of ... 或 As ... develops。', '六级-写作表达', 1, '整理高频中文表达的地道改写。', 0, NULL, 1, '2026-03-24 14:00:00', '2026-03-27 13:20:00'),

    (501201, 1, 301, 'photo', 203201, '考研政治：新民主主义革命的领导力量是什么？', '误答为民族资产阶级。', '领导力量是无产阶级，中国共产党是最高政治领导力量。', '政治-毛中特', 4, '复盘“领导力量、对象、动力、性质”四个固定考点。', 1, 92, 3, '2026-03-21 07:50:00', '2026-03-27 19:30:00'),
    (501202, 1, 301, 'photo', 203202, '考研政治：社会主义核心价值观中国家层面的表述有哪些？', '把“爱国、敬业、诚信、友善”写成国家层面。', '国家层面是富强、民主、文明、和谐。', '政治-思修法基', 4, '把国家、社会、个人三个层面的关键词分栏记忆。', 1, 89, 2, '2026-03-21 10:30:00', '2026-03-27 19:50:00'),
    (501203, 1, 301, 'photo', 203203, '考研数学：若 det(A)≠0，可以推出什么结论？', '只答出 A 有逆矩阵，漏掉满秩结论。', '可推出 A 可逆、矩阵满秩、齐次方程只有零解等一系列等价结论。', '数学-线代', 3, '把“矩阵可逆等价命题”整理成速记表。', 0, NULL, 2, '2026-03-22 08:00:00', '2026-03-27 20:10:00'),
    (501204, 1, 301, 'photo', 203204, '考研数学：定积分换元时最容易忽略的步骤是什么？', '只替换被积函数，没有同步更换积分上下限。', '定积分换元后必须同步变换积分区间，否则结果容易出错。', '数学-积分', 3, '把“换元 + 换限”写成固定检查项。', 0, NULL, 2, '2026-03-22 11:45:00', '2026-03-27 20:30:00'),
    (501205, 1, 301, 'photo', 203205, '考研英语长难句中 which often points to a broader issue. 其中 which 指代什么？', '机械地指代最近的单词，没有回看整个前半句。', 'which 常指代前面整个事实或主句内容，需要结合语义整体判断。', '英语-长难句', 3, '先找主干，再判断代词指代。', 0, NULL, 2, '2026-03-23 09:40:00', '2026-03-27 20:50:00'),
    (501206, 1, 301, 'photo', 203206, '考研政治：实践为什么是检验真理的唯一标准？', '只答“因为实践重要”，缺少理论层面的说明。', '因为实践具有直接现实性，能够把主观认识同客观实际联系起来并接受检验。', '政治-马原', 2, '补足“直接现实性”这一关键词。', 1, 86, 1, '2026-03-23 14:20:00', '2026-03-26 19:20:00'),
    (501207, 1, 301, 'photo', 203207, '概率论：离散型随机变量期望的定义公式是什么？', '把期望写成各取值直接相加。', '应为 E(X)=Σ[x_i·P(X=x_i)]，是取值与其概率的乘积求和。', '数学-概率论', 2, '复盘“值 × 概率”这个核心结构。', 0, NULL, 1, '2026-03-24 08:30:00', '2026-03-27 21:10:00'),
    (501208, 1, 301, 'photo', 203208, '考研英语写作中图画作文首段最重要的两步是什么？', '直接展开原因分析，忽略图画描述。', '先客观描述图画内容，再点出寓意或主题句，为后文分析铺垫。', '英语-写作结构', 1, '首段固定为“描述图画 + 点明寓意”。', 0, NULL, 1, '2026-03-24 16:00:00', '2026-03-27 21:30:00');

-- 4.5 知识点掌握度：0 条（按要求移除内部种子数据）
INSERT INTO knowledge_tags (
    id, user_id, knowledge_tag, mastery_level, wrong_count, created_at, updated_at
)
SELECT
    600000 + u.slot * 1000 + s.n AS id,
    u.user_id,
    CONCAT(
            CASE u.preset
                WHEN 'CUSTOM' THEN '通用学习-'
                WHEN 'CET' THEN '四六级-'
                ELSE '考研-'
                END,
            CASE MOD(s.n, 12)
                WHEN 0 THEN '阅读定位'
                WHEN 1 THEN '写作结构'
                WHEN 2 THEN '翻译搭配'
                WHEN 3 THEN '逻辑推理'
                WHEN 4 THEN '公式计算'
                WHEN 5 THEN '论证表达'
                WHEN 6 THEN '主观题模板'
                WHEN 7 THEN '术语辨析'
                WHEN 8 THEN '复盘执行'
                WHEN 9 THEN '时间管理'
                WHEN 10 THEN '证据提取'
                ELSE '概念理解'
                END,
            '-',
            LPAD(s.n, 2, '0')
    ) AS knowledge_tag,
    ROUND((58 + MOD(s.n * 5, 35)) / 100.0, 2) AS mastery_level,
    1 + MOD(s.n, 10) AS wrong_count,
    TIMESTAMP('2026-01-05 08:00:00') + INTERVAL (u.slot * 80 + s.n) MINUTE AS created_at,
    TIMESTAMP('2026-03-12 08:00:00') + INTERVAL (u.slot * 80 + s.n) MINUTE AS updated_at
FROM (
         SELECT 1 AS slot, 1 AS user_id, 'CUSTOM' AS preset
         UNION ALL SELECT 2, 1, 'CET'
         UNION ALL SELECT 3, 1, 'POSTGRAD'
     ) u
         JOIN tmp_seq_1_1000 s ON s.n <= 0;

-- 4.6 推荐题单：0 条（按要求移除内部种子数据）
INSERT INTO recommendations (
    id, user_id, space_id, question_text, knowledge_tag, reason, answer_text, priority, created_at
)
SELECT
    700000 + u.slot * 1000 + s.n AS id,
    u.user_id,
    u.space_id,
    CASE u.preset
        WHEN 'CUSTOM' THEN
            CASE MOD(s.n, 8)
                WHEN 0 THEN '推荐训练：提取“2026年上半年考试时间”中的笔试与口语日期并完成核对。'
                WHEN 1 THEN '推荐训练：提取“2026年上半年考试报名提示”两条关键提示并写出处。'
                WHEN 2 THEN '推荐训练：提取“2025下半年全国大学英语四、六级考试（CET）考生须知”中的 CET6 报考门槛。'
                WHEN 3 THEN '推荐训练：提取“2025下半年全国大学英语四、六级考试（CET）考生须知”中的成绩发布时间。'
                WHEN 4 THEN '推荐训练：提取“2026年全国硕士研究生招生考试报名公告”中的网上报名时间。'
                WHEN 5 THEN '推荐训练：提取“2026年全国硕士研究生招生考试报名公告”中的网上确认组织方式。'
                WHEN 6 THEN '推荐训练：核对“复试基本要求”中哲学[01]与经济学[02]A类分数。'
                ELSE '推荐训练：核对“复试基本要求”中教育[0451]A类分数并写出字段对应。'
                END
        WHEN 'CET' THEN
            CASE MOD(s.n, 8)
                WHEN 0 THEN 'CET推荐：核对“2026年上半年考试时间”笔试日期。'
                WHEN 1 THEN 'CET推荐：核对“2026年上半年考试时间”中 CET4/CET6 口语日期。'
                WHEN 2 THEN 'CET推荐：核对报名提示中的缴费时限。'
                WHEN 3 THEN 'CET推荐：核对考生须知中的 CET6 报考门槛。'
                WHEN 4 THEN 'CET推荐：核对考生须知中的成绩发布时间与发布平台。'
                WHEN 5 THEN 'CET推荐：核对考生须知中的电子成绩报告单说明。'
                WHEN 6 THEN 'CET推荐：核对考生须知中的退费条件。'
                ELSE 'CET推荐：核对报名网站域名与准考证下载时间描述。'
                END
        ELSE
            CASE MOD(s.n, 8)
                WHEN 0 THEN '考研推荐：核对“2026年全国硕士研究生招生考试报名公告”网报时间。'
                WHEN 1 THEN '考研推荐：核对“2026年全国硕士研究生招生考试报名公告”网上确认组织方式。'
                WHEN 2 THEN '考研推荐：核对国家线中哲学[01]A类分数。'
                WHEN 3 THEN '考研推荐：核对国家线中经济学[02]A类分数。'
                WHEN 4 THEN '考研推荐：核对国家线中教育[0451]A类分数。'
                WHEN 5 THEN '考研推荐：核对“教育部部署2026年全国硕士研究生考试招生工作”标题与来源。'
                WHEN 6 THEN '考研推荐：核对“北京市2026年全国硕士研究生招生考试网上报名公告”标题。'
                ELSE '考研推荐：核对“四川省2026年全国硕士研究生招生考试报名信息网上确认公告”标题。'
                END
        END AS question_text,
    CASE u.preset
        WHEN 'CUSTOM' THEN CONCAT('公告提取-弱项-', LPAD(MOD(s.n, 18) + 1, 2, '0'))
        WHEN 'CET' THEN CONCAT('CET公告-弱项-', LPAD(MOD(s.n, 18) + 1, 2, '0'))
        ELSE CONCAT('考研公告-弱项-', LPAD(MOD(s.n, 18) + 1, 2, '0'))
        END AS knowledge_tag,
    CONCAT(
            '推荐理由：近两周该类公告信息核对错误率偏高（第',
            MOD(s.n, 3) + 1,
            '层优先级），建议按“先定位原文，再填写结论”的流程。'
    ) AS reason,
    CASE
        WHEN MOD(s.n, 4) = 0 THEN '参考思路：先写公告标题，再抄录原文关键词（时间/分数/规则），最后写结论。'
        WHEN MOD(s.n, 4) = 1 THEN '参考思路：对照官方页面逐项核对，不使用记忆补全。'
        ELSE NULL
        END AS answer_text,
    1 + MOD(s.n, 5) AS priority,
    TIMESTAMP('2026-01-06 08:00:00') + INTERVAL (u.slot * 300 + s.n) MINUTE AS created_at
FROM (
         SELECT 1 AS slot, 1 AS user_id, 101 AS space_id, 'CUSTOM' AS preset
         UNION ALL SELECT 2, 1, 201, 'CET'
         UNION ALL SELECT 3, 1, 301, 'POSTGRAD'
     ) u
         JOIN tmp_seq_1_1000 s ON s.n <= 0;

-- 4.7 助教对话消息：720 条（demo 用户 * 3 空间 * 240）
-- 4.7 assistant_messages seed (first init)
INSERT INTO assistant_messages (
    id, user_id, role, content, created_at
)
SELECT
    850000 + u.slot * 1000 + s.n AS id,
    u.user_id,
    IF(MOD(s.n, 2) = 0, 'assistant', 'user') AS role,
    CASE
        WHEN MOD(s.n, 2) = 0 THEN
            CASE u.preset
                WHEN 'CUSTOM' THEN CONCAT(
                    CASE MOD(FLOOR((s.n + 1) / 2), 8)
                        WHEN 0 THEN '助教：先做一件最重要的事，再进入错题复盘。'
                        WHEN 1 THEN '助教：今天按“任务-练习-复盘”三段走，不要并行开太多口。'
                        WHEN 2 THEN '助教：先完成最低交付，再做增强项，节奏会更稳。'
                        WHEN 3 THEN '助教：你先用 25 分钟专注块推进主任务。'
                        WHEN 4 THEN '助教：先把昨天未闭环任务补齐，再开新任务。'
                        WHEN 5 THEN '助教：拍题后别急着下一题，先写 2 行错因。'
                        WHEN 6 THEN '助教：今天重点是执行率，不是任务数量。'
                        ELSE '助教：先把开始门槛降下来，完成第一步就会顺。'
                    END,
                    ' 今日建议总学习时长 ',
                    45 + MOD(s.n * 7, 56),
                    ' 分钟。'
                )
                WHEN 'CET' THEN CONCAT(
                    CASE MOD(FLOOR((s.n + 1) / 2), 8)
                        WHEN 0 THEN '助教：阅读先做定位题，再做主旨题，减少盲猜。'
                        WHEN 1 THEN '助教：听力先抓转折和因果，第二遍补细节。'
                        WHEN 2 THEN '助教：写作先列 3 个观点支点，再扩展句。'
                        WHEN 3 THEN '助教：翻译先定主干，再补修饰，保证句子完整。'
                        WHEN 4 THEN '助教：词汇别孤立背，今天按主题串联。'
                        WHEN 5 THEN '助教：先做 1 套小卷，错题当天回看。'
                        WHEN 6 THEN '助教：阅读限时训练优先，先保正确率再提速。'
                        ELSE '助教：作文今天只打磨一个主体段，质量优先。'
                    END,
                    ' 本轮建议完成 ',
                    2 + MOD(s.n, 3),
                    ' 个英语小任务。'
                )
                ELSE CONCAT(
                    CASE MOD(FLOOR((s.n + 1) / 2), 8)
                        WHEN 0 THEN '助教：政治先背框架，再做材料映射。'
                        WHEN 1 THEN '助教：考研英语先做精读，再做同题型迁移。'
                        WHEN 2 THEN '助教：专业课先做一道深复盘题，胜过刷三道浅题。'
                        WHEN 3 THEN '助教：今天三科都碰一下，但主攻一科。'
                        WHEN 4 THEN '助教：复试表达每天录 3 分钟，迭代表述。'
                        WHEN 5 THEN '助教：主观题先列提纲，再填充论据。'
                        WHEN 6 THEN '助教：把近三天错误集中在一页做二次归纳。'
                        ELSE '助教：先完成政治+英语基础任务，再开专业课拓展。'
                    END,
                    ' 今日优先级 ',
                    1 + MOD(s.n, 3),
                    '。'
                )
            END
        ELSE
            CASE u.preset
                WHEN 'CUSTOM' THEN CONCAT(
                    CASE MOD(FLOOR((s.n + 1) / 2), 8)
                        WHEN 0 THEN '学生：我总是开始很快，但中途容易分心。'
                        WHEN 1 THEN '学生：今天任务有点多，我怕做不完。'
                        WHEN 2 THEN '学生：我拍题后只看答案，复盘总是断掉。'
                        WHEN 3 THEN '学生：我不知道先做哪一个最值。'
                        WHEN 4 THEN '学生：我昨天计划没执行完，今天有点乱。'
                        WHEN 5 THEN '学生：我做完题很少记错因，后面又错。'
                        WHEN 6 THEN '学生：我想把节奏稳定下来，不想三天打鱼。'
                        ELSE '学生：我容易把简单任务拖到最后。'
                    END,
                    ' 我今天可投入 ',
                    40 + MOD(s.n * 5, 61),
                    ' 分钟。'
                )
                WHEN 'CET' THEN CONCAT(
                    CASE MOD(FLOOR((s.n + 1) / 2), 8)
                        WHEN 0 THEN '学生：阅读我能看懂，但主旨题经常选错。'
                        WHEN 1 THEN '学生：听力总在细节题丢分。'
                        WHEN 2 THEN '学生：写作句子太单一，拿不到高分。'
                        WHEN 3 THEN '学生：翻译时句子结构总是断。'
                        WHEN 4 THEN '学生：词汇记了又忘，复现率太低。'
                        WHEN 5 THEN '学生：限时做卷时心态容易崩。'
                        WHEN 6 THEN '学生：我不知道听力和阅读该先提哪一块。'
                        ELSE '学生：作文模板会背，但落题不自然。'
                    END,
                    ' 我这周已完成 ',
                    1 + MOD(s.n, 6),
                    ' 次英语训练。'
                )
                ELSE CONCAT(
                    CASE MOD(FLOOR((s.n + 1) / 2), 8)
                        WHEN 0 THEN '学生：政治选择题还行，但主观题写不满。'
                        WHEN 1 THEN '学生：考研英语速度慢，后面来不及。'
                        WHEN 2 THEN '学生：专业课会做但表达不够规范。'
                        WHEN 3 THEN '学生：三科并行时我总顾此失彼。'
                        WHEN 4 THEN '学生：复试表达不连贯，开口会卡壳。'
                        WHEN 5 THEN '学生：背过的知识点到题目里用不出来。'
                        WHEN 6 THEN '学生：我想知道今天该主攻哪一科。'
                        ELSE '学生：我最近执行还行，但复盘深度不够。'
                    END,
                    ' 距离目标日期还有 ',
                    90 + MOD(s.n * 3, 160),
                    ' 天。'
                )
            END
    END AS content,
    TIMESTAMP('2026-01-07 08:00:00') + INTERVAL (u.slot * 360 + s.n) MINUTE AS created_at
FROM (
         SELECT 1 AS slot, 1 AS user_id, 'CUSTOM' AS preset
         UNION ALL SELECT 2, 1, 'CET'
         UNION ALL SELECT 3, 1, 'POSTGRAD'
     ) u
         JOIN tmp_seq_1_1000 s ON s.n <= 240;

INSERT INTO study_reports (
    id, user_id, report_date, week_start, week_end, total_problems, correct_problems, total_recites, avg_recite_accuracy, created_at, updated_at
)
SELECT
    900000 + s.n AS id,
    u.user_id,
    DATE('2025-03-02') + INTERVAL (s.n * 7) DAY AS report_date,
    DATE('2025-03-02') + INTERVAL (s.n * 7 - 6) DAY AS week_start,
    DATE('2025-03-02') + INTERVAL (s.n * 7) DAY AS week_end,
    28 + MOD(s.n * 4, 42) AS total_problems,
    17 + MOD(s.n * 3, 33) AS correct_problems,
    9 + MOD(s.n, 13) AS total_recites,
    ROUND(71 + MOD(s.n * 5, 24), 2) AS avg_recite_accuracy,
    TIMESTAMP('2025-03-02 20:00:00') + INTERVAL s.n DAY AS created_at,
    TIMESTAMP('2025-03-03 08:00:00') + INTERVAL s.n DAY AS updated_at
FROM (
         SELECT 1 AS user_id
     ) u
         JOIN tmp_seq_1_1000 s ON s.n <= 156;

-- 4.9 学习计划：1080 条（demo 用户 * 3 空间 * 360 天）
INSERT INTO study_plans (
    id, user_id, space_id, plan_type, title, start_date, end_date, is_long_term, status, source, created_at, updated_at
)
SELECT
    1000000 + u.slot * 10000 + s.n AS id,
    u.user_id,
    u.space_id,
    CASE MOD(s.n, 3)
        WHEN 0 THEN 'DAILY'
        WHEN 1 THEN 'WEEKLY'
        ELSE 'PHASE'
        END AS plan_type,
    CONCAT(
            CASE u.preset
                WHEN 'CUSTOM' THEN
                    CASE MOD(s.n, 6)
                        WHEN 0 THEN '完成核心任务并写三行复盘'
                        WHEN 1 THEN '错题二刷与错因归类'
                        WHEN 2 THEN '拍题后整理知识点卡片'
                        WHEN 3 THEN '背诵训练与语音纠错'
                        WHEN 4 THEN '资料清单复盘与更新'
                        ELSE '周目标拆解与执行检查'
                        END
                WHEN 'CET' THEN
                    CASE MOD(s.n, 6)
                        WHEN 0 THEN '阅读定位专项训练'
                        WHEN 1 THEN '听力细节题计时训练'
                        WHEN 2 THEN '翻译搭配积累与应用'
                        WHEN 3 THEN '写作模板内化训练'
                        WHEN 4 THEN '词汇同义替换复习'
                        ELSE '整套小卷实战与复盘'
                        END
                ELSE
                    CASE MOD(s.n, 6)
                        WHEN 0 THEN '政治主观题框架训练'
                        WHEN 1 THEN '考研英语阅读精读'
                        WHEN 2 THEN '教育学术语系统整理'
                        WHEN 3 THEN '专业课案例分析训练'
                        WHEN 4 THEN '复试表达录音纠偏'
                        ELSE '周度综合回顾与调参'
                        END
                END,
            '（第', s.n, '天）'
    ) AS title,
    DATE('2025-04-01') + INTERVAL s.n DAY AS start_date,
    DATE('2025-04-01') + INTERVAL (s.n + MOD(s.n, 2)) DAY AS end_date,
    IF(MOD(s.n, 9) = 0, 1, 0) AS is_long_term,
    CASE
        WHEN MOD(s.n, 6) IN (0, 1) THEN 'DONE'
        WHEN MOD(s.n, 6) IN (2, 3) THEN 'IN_PROGRESS'
        ELSE 'PENDING'
        END AS status,
    CASE WHEN MOD(s.n, 4) = 0 THEN 'AUTO' ELSE 'MANUAL' END AS source,
    TIMESTAMP('2025-03-20 08:00:00') + INTERVAL (u.slot * 420 + s.n) MINUTE AS created_at,
    TIMESTAMP('2026-03-20 08:00:00') + INTERVAL (u.slot * 420 + s.n) MINUTE AS updated_at
FROM (
         SELECT 1 AS slot, 1 AS user_id, 101 AS space_id, 'CUSTOM' AS preset
         UNION ALL SELECT 2, 1, 201, 'CET'
         UNION ALL SELECT 3, 1, 301, 'POSTGRAD'
     ) u
         JOIN tmp_seq_1_1000 s ON s.n <= 360;

-- 4.9B 近7天学习任务补充（用于演示“完成任务数”趋势，主空间：101）
INSERT INTO study_plans (
    id, user_id, space_id, plan_type, title, start_date, end_date, is_long_term, status, source, created_at, updated_at
)
VALUES
    (1100001, 1, 101, 'DAILY', '周六：完成1组公告信息提取', '2026-03-21', '2026-03-21', 0, 'DONE', 'MANUAL', '2026-03-21 08:10:00', '2026-03-21 20:10:00'),
    (1100002, 1, 101, 'DAILY', '周六：错题二刷（未完成）', '2026-03-21', '2026-03-21', 0, 'PENDING', 'MANUAL', '2026-03-21 08:20:00', '2026-03-21 20:20:00'),
    (1100003, 1, 101, 'DAILY', '周六：背诵口述复盘（未完成）', '2026-03-21', '2026-03-21', 0, 'PENDING', 'MANUAL', '2026-03-21 08:30:00', '2026-03-21 20:30:00'),

    (1100004, 1, 101, 'DAILY', '周日：核对CET时间与报名提示', '2026-03-22', '2026-03-22', 0, 'DONE', 'MANUAL', '2026-03-22 08:10:00', '2026-03-22 20:10:00'),
    (1100005, 1, 101, 'DAILY', '周日：整理错因卡片（未完成）', '2026-03-22', '2026-03-22', 0, 'PENDING', 'MANUAL', '2026-03-22 08:20:00', '2026-03-22 20:20:00'),
    (1100006, 1, 101, 'DAILY', '周日：口述训练（未完成）', '2026-03-22', '2026-03-22', 0, 'PENDING', 'MANUAL', '2026-03-22 08:30:00', '2026-03-22 20:30:00'),

    (1100007, 1, 101, 'DAILY', '周一：公告提取训练A', '2026-03-23', '2026-03-23', 0, 'DONE', 'MANUAL', '2026-03-23 08:10:00', '2026-03-23 21:10:00'),
    (1100008, 1, 101, 'DAILY', '周一：错题复盘与改写', '2026-03-23', '2026-03-23', 0, 'DONE', 'MANUAL', '2026-03-23 08:20:00', '2026-03-23 21:20:00'),
    (1100009, 1, 101, 'DAILY', '周一：背诵达标训练', '2026-03-23', '2026-03-23', 0, 'DONE', 'MANUAL', '2026-03-23 08:30:00', '2026-03-23 21:30:00'),

    (1100010, 1, 101, 'DAILY', '周二：公告提取训练B', '2026-03-24', '2026-03-24', 0, 'DONE', 'MANUAL', '2026-03-24 08:10:00', '2026-03-24 21:10:00'),
    (1100011, 1, 101, 'DAILY', '周二：题目核对与校验', '2026-03-24', '2026-03-24', 0, 'DONE', 'MANUAL', '2026-03-24 08:20:00', '2026-03-24 21:20:00'),
    (1100012, 1, 101, 'DAILY', '周二：复盘总结输出', '2026-03-24', '2026-03-24', 0, 'DONE', 'MANUAL', '2026-03-24 08:30:00', '2026-03-24 21:30:00'),

    (1100013, 1, 101, 'DAILY', '周三：公告提取训练C', '2026-03-25', '2026-03-25', 0, 'DONE', 'MANUAL', '2026-03-25 08:10:00', '2026-03-25 21:10:00'),
    (1100014, 1, 101, 'DAILY', '周三：错题再练', '2026-03-25', '2026-03-25', 0, 'DONE', 'MANUAL', '2026-03-25 08:20:00', '2026-03-25 21:20:00'),
    (1100015, 1, 101, 'DAILY', '周三：背诵巩固', '2026-03-25', '2026-03-25', 0, 'DONE', 'MANUAL', '2026-03-25 08:30:00', '2026-03-25 21:30:00'),

    (1100016, 1, 101, 'DAILY', '周四：公告题专项检查', '2026-03-26', '2026-03-26', 0, 'DONE', 'MANUAL', '2026-03-26 08:10:00', '2026-03-26 21:10:00'),
    (1100017, 1, 101, 'DAILY', '周四：完成错题闭环', '2026-03-26', '2026-03-26', 0, 'DONE', 'MANUAL', '2026-03-26 08:20:00', '2026-03-26 21:20:00'),
    (1100018, 1, 101, 'DAILY', '周四：复述练习（进行中）', '2026-03-26', '2026-03-26', 0, 'IN_PROGRESS', 'MANUAL', '2026-03-26 08:30:00', '2026-03-26 21:30:00'),

    (1100019, 1, 101, 'DAILY', '周五：周度收口任务A', '2026-03-27', '2026-03-27', 0, 'DONE', 'MANUAL', '2026-03-27 08:10:00', '2026-03-27 21:10:00'),
    (1100020, 1, 101, 'DAILY', '周五：周度收口任务B', '2026-03-27', '2026-03-27', 0, 'DONE', 'MANUAL', '2026-03-27 08:20:00', '2026-03-27 21:20:00'),
    (1100021, 1, 101, 'DAILY', '周五：补齐未完成项', '2026-03-27', '2026-03-27', 0, 'PENDING', 'MANUAL', '2026-03-27 08:30:00', '2026-03-27 21:30:00');

DROP TEMPORARY TABLE IF EXISTS tmp_seq_1_1000;
