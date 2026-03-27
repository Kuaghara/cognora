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
                WHEN 0 THEN '数学：已知函数 f(x)=x^2-4x+3，求最小值并写出取值条件。'
                WHEN 1 THEN '逻辑：已知社团A有28人、B有24人、两者都参加10人，求至少参加一个社团的人数。'
                WHEN 2 THEN '语文阅读：请概括该段主旨，并说明作者使用的论证方式。'
                WHEN 3 THEN '物理：匀加速直线运动中，v0=2m/s，a=3m/s²，求4秒位移。'
                WHEN 4 THEN '化学：写出 Na2CO3 与稀盐酸反应的离子方程式。'
                WHEN 5 THEN '英语翻译：将“只有长期复盘，学习效率才会稳定提升”译成英文。'
                WHEN 6 THEN '历史：比较洋务运动与戊戌变法在目标上的主要差异。'
                ELSE '政治：结合案例解释“实践是检验真理的唯一标准”。'
                END
        WHEN 'CET' THEN
            CASE MOD(s.n, 8)
                WHEN 0 THEN '四级阅读：作者对线上课程的总体态度是什么？请给出依据。'
                WHEN 1 THEN '六级翻译：将“数字技术正在重塑大学课堂的互动方式”译成英文。'
                WHEN 2 THEN '完形填空：根据上下文选择最恰当的连接词并说明理由。'
                WHEN 3 THEN '听力细节：对话中女生最终建议男生采取什么做法？'
                WHEN 4 THEN '写作任务：围绕“大学生是否应参加志愿服务”写出提纲。'
                WHEN 5 THEN '阅读匹配：请将段落主题与给定标题逐一对应。'
                WHEN 6 THEN '词汇替换：将句中高频动词替换为正式书面表达。'
                ELSE '长篇阅读：判断信息是否与原文一致并标注证据句。'
                END
        ELSE
            CASE MOD(s.n, 8)
                WHEN 0 THEN '政治：简述新发展理念五个方面及其内在统一关系。'
                WHEN 1 THEN '考研英语：分析作者在第二段设置反例的论证目的。'
                WHEN 2 THEN '教育学综合：说明形成性评价与终结性评价的差异。'
                WHEN 3 THEN '专业课：结合案例分析技术接受模型中的知觉有用性。'
                WHEN 4 THEN '政治主观题：从历史主动精神角度分析青年责任。'
                WHEN 5 THEN '英语翻译：将“高质量发展需要制度创新与人才支撑”译成英文。'
                WHEN 6 THEN '名词解释：学习分析（Learning Analytics）的核心价值。'
                ELSE '复试表达：用1分钟介绍你的研究兴趣、方法与预期贡献。'
                END
        END AS question_text,
    CASE u.preset
        WHEN 'CUSTOM' THEN CONCAT('OCR识别片段：', '函数最值、集合运算、实验方程式、论证结构等综合练习。')
        WHEN 'CET' THEN CONCAT('OCR识别片段：', '阅读定位、听力关键信息、翻译搭配、写作句式。')
        ELSE CONCAT('OCR识别片段：', '政治主观题关键词、英语长难句、教育学术语、复试口述素材。')
        END AS ocr_text,
    CASE u.preset
        WHEN 'CUSTOM' THEN '标准答案：先明确考点，再分步推导，最后给出结论并做单位或逻辑校验。'
        WHEN 'CET' THEN '标准答案：先定位原文证据，再用规范表达组织答案，避免口语化与模板堆砌。'
        ELSE '标准答案：先给理论定义，再联系题干场景论证，最后回到结论并给可执行建议。'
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
        WHEN 'CUSTOM' THEN CONCAT('["数学基础","逻辑表达","学习方法"]')
        WHEN 'CET' THEN CONCAT('["阅读定位","翻译表达","写作结构"]')
        ELSE CONCAT('["政治主观题","考研英语","专业课术语"]')
        END AS knowledge_tags_json,
    TIMESTAMP('2026-01-01 07:00:00') + INTERVAL (u.slot * 300 + s.n) MINUTE AS created_at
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
                    WHEN 0 THEN '围绕“目标拆解-执行-复盘”说明今日学习闭环。'
                    WHEN 1 THEN '说明你如何从错题中提炼高频失分点。'
                    WHEN 2 THEN '描述一次番茄钟学习法的完整执行过程。'
                    WHEN 3 THEN '解释你如何把大任务拆成可执行小步骤。'
                    WHEN 4 THEN '复述“先做最重要的一件事”在学习中的应用。'
                    WHEN 5 THEN '描述你如何安排拍题、整理、复盘的先后顺序。'
                    WHEN 6 THEN '说明一次“计划未完成”后的调整策略。'
                    WHEN 7 THEN '复述你如何记录并纠正粗心类错误。'
                    WHEN 8 THEN '描述你如何在一天结束前完成学习复盘。'
                    ELSE '解释为什么学习记录要包含“下一步动作”。'
                END
            )
        WHEN 'CET' THEN CONCAT(
                '第', LPAD(s.n, 3, '0'), '条｜参考文本：',
                CASE MOD(s.n, 10)
                    WHEN 0 THEN '请用英文概述大学生时间管理的三条可执行建议。'
                    WHEN 1 THEN '请用英文说明如何提升听力细节题正确率。'
                    WHEN 2 THEN '请用英文描述一段高效阅读定位流程。'
                    WHEN 3 THEN '请用英文解释写作首段如何表达立场。'
                    WHEN 4 THEN '请用英文举例说明连接词在作文中的作用。'
                    WHEN 5 THEN '请用英文阐述如何准备翻译中的高频搭配。'
                    WHEN 6 THEN '请用英文总结一套限时阅读训练方法。'
                    WHEN 7 THEN '请用英文说明如何做听力错因复盘。'
                    WHEN 8 THEN '请用英文介绍如何整理写作模板库。'
                    ELSE '请用英文描述你本周的四六级学习计划。'
                END
            )
        ELSE CONCAT(
                '第', LPAD(s.n, 3, '0'), '条｜参考文本：',
                CASE MOD(s.n, 10)
                    WHEN 0 THEN '说明政治主观题中“理论-材料-结论”三段式写法。'
                    WHEN 1 THEN '复述你如何从材料中提取政治关键词。'
                    WHEN 2 THEN '说明考研英语精读的核心步骤。'
                    WHEN 3 THEN '解释专业课名词解释题的高分结构。'
                    WHEN 4 THEN '描述复试口语中“问题-方法-结果”表达框架。'
                    WHEN 5 THEN '说明你如何安排三科并行复习节奏。'
                    WHEN 6 THEN '复述一次政治主观题限时训练流程。'
                    WHEN 7 THEN '解释专业课错题的二次复盘方法。'
                    WHEN 8 THEN '说明你如何准备院校复试信息核验清单。'
                    ELSE '描述你本周考研学习的主线任务与调整。'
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
    TIMESTAMP('2026-01-02 07:30:00') + INTERVAL (u.slot * 220 + s.n) MINUTE AS created_at
FROM (
         SELECT 1 AS slot, 1 AS user_id, 101 AS space_id, 'CUSTOM' AS preset
         UNION ALL SELECT 2, 1, 201, 'CET'
         UNION ALL SELECT 3, 1, 301, 'POSTGRAD'
     ) u
         JOIN tmp_seq_1_1000 s ON s.n <= 60;

-- 4.3 背诵素材：72 条（demo 用户 * 3 类型 * 24）
INSERT INTO recite_articles (
    id, user_id, title, content, source_label, is_builtin, is_deleted, created_at, updated_at
)
SELECT
    400000 + u.slot * 1000 + s.n AS id,
    u.user_id,
    CONCAT(CASE u.preset WHEN 'CUSTOM' THEN '学习方法口述素材' WHEN 'CET' THEN '四六级表达素材' ELSE '考研复试表达素材' END, '｜主题', LPAD(s.n, 2, '0')) AS title,
    CASE u.preset
        WHEN 'CUSTOM' THEN
            CASE MOD(s.n, 8)
                WHEN 0 THEN '正文：围绕“今日目标、执行证据、复盘结论”做60秒口述，要求至少给出1条可验证结果。'
                WHEN 1 THEN '正文：描述一次番茄钟训练，强调中断后如何恢复任务链。'
                WHEN 2 THEN '正文：复述你如何从错题中提取高频错因，并形成次日改进动作。'
                WHEN 3 THEN '正文：说明你如何把一个大任务拆成3个可执行子任务。'
                WHEN 4 THEN '正文：口述拍题后“核对答案-记录错因-二次练习”的完整闭环。'
                WHEN 5 THEN '正文：复述一次计划延期后的调整策略，重点说明取舍原则。'
                WHEN 6 THEN '正文：说明你如何用学习日志跟踪效率波动与专注时段。'
                ELSE '正文：围绕“先完成最低交付，再做增强项”做1分钟表达训练。'
                END
        WHEN 'CET' THEN
            CASE MOD(s.n, 8)
                WHEN 0 THEN '正文：围绕“大学生时间管理”完成观点-理由-例子三句表达。'
                WHEN 1 THEN '正文：描述提高听力细节题准确率的训练流程，包含精听与复盘。'
                WHEN 2 THEN '正文：说明如何在阅读题中快速定位证据句并排除干扰项。'
                WHEN 3 THEN '正文：围绕“志愿服务”给出写作首段立场表达模板。'
                WHEN 4 THEN '正文：练习“数字教育”主题翻译，关注主干句与搭配准确性。'
                WHEN 5 THEN '正文：口述一段作文结尾，要求包含建议句与价值提升句。'
                WHEN 6 THEN '正文：复述你本周四六级任务安排，说明优先级依据。'
                ELSE '正文：围绕“科技与学习”完成一段80词左右英文口头输出。'
                END
        ELSE
            CASE MOD(s.n, 8)
                WHEN 0 THEN '正文：围绕“理论-材料-结论”复述一段政治主观题答案。'
                WHEN 1 THEN '正文：用“问题-方法-结果”框架进行1分钟复试自我介绍。'
                WHEN 2 THEN '正文：说明你如何从考研英语文章中提炼作者态度与论证线。'
                WHEN 3 THEN '正文：复述专业课名词解释题的高分表达模板。'
                WHEN 4 THEN '正文：描述你本周政治背诵计划及检验方式。'
                WHEN 5 THEN '正文：口述一次专业课真题复盘，突出错因与改法。'
                WHEN 6 THEN '正文：说明三科并行时的时间分配与调整策略。'
                ELSE '正文：围绕“院校信息核验”复述复试前信息准备流程。'
                END
        END AS content,
    '自定义' AS source_label,
    0 AS is_builtin,
    0 AS is_deleted,
    TIMESTAMP('2026-01-03 08:00:00') + INTERVAL (u.slot * 150 + s.n) MINUTE AS created_at,
    TIMESTAMP('2026-03-05 08:00:00') + INTERVAL (u.slot * 150 + s.n) MINUTE AS updated_at
FROM (
         SELECT 1 AS slot, 1 AS user_id, 'CUSTOM' AS preset
         UNION ALL SELECT 2, 1, 'CET'
         UNION ALL SELECT 3, 1, 'POSTGRAD'
     ) u
         JOIN tmp_seq_1_1000 s ON s.n <= 24;

-- 4.4 错题本：180 条（demo 用户 * 3 空间 * 60）【题干去重，避免列表重复卡片】
INSERT INTO wrong_book (
    id, user_id, space_id, source_type, source_record_id, question_text, wrong_answer, correct_answer, knowledge_tag, priority, note, cleaned_by_ai, clean_confidence, error_count, created_at, updated_at
)
SELECT
    500000 + u.slot * 1000 + s.n AS id,
    u.user_id,
    u.space_id,
    'photo' AS source_type,
    200000 + u.slot * 1000 + s.n AS source_record_id,
    CONCAT(
        '错题#', LPAD(s.n, 3, '0'), '｜',
        CASE u.preset
            WHEN 'CUSTOM' THEN
                CASE MOD(s.n, 10)
                    WHEN 0 THEN '函数题：f(x)=x^2-4x+3 的最小值求解中，顶点坐标法为何更高效？'
                    WHEN 1 THEN '概率题：两次独立抽样命中事件A的概率如何计算？'
                    WHEN 2 THEN '语文阅读：作者在第三段使用反问句的作用是什么？'
                    WHEN 3 THEN '物理计算：匀加速位移公式适用条件是什么？'
                    WHEN 4 THEN '化学方程：离子方程式中旁观离子应如何处理？'
                    WHEN 5 THEN '英语翻译：如何处理“只有……才……”的倒装结构？'
                    WHEN 6 THEN '历史比较：洋务与维新在“制度变革”层面的差异是什么？'
                    WHEN 7 THEN '政治概念：为什么说实践具有直接现实性？'
                    WHEN 8 THEN '写作表达：论证段如何避免空泛口号化表述？'
                    ELSE '学习方法：番茄钟执行后为什么还需要5分钟复盘记录？'
                    END
            WHEN 'CET' THEN
                CASE MOD(s.n, 10)
                    WHEN 0 THEN '阅读主旨：作者支持线上课程的核心理由是什么？'
                    WHEN 1 THEN '听力细节：对话中转折词后真正结论是什么？'
                    WHEN 2 THEN '翻译表达：“促进高质量发展”应优先使用哪类英文搭配？'
                    WHEN 3 THEN '写作开头：如何在首段同时完成背景引入与立场表达？'
                    WHEN 4 THEN '选词填空：however 与 therefore 在语义功能上如何区分？'
                    WHEN 5 THEN '段落匹配：如何快速定位“原因解释段”？'
                    WHEN 6 THEN '长难句：which 引导的从句在句中修饰哪一成分？'
                    WHEN 7 THEN '作文结尾：如何给出可执行建议而不是口号式结论？'
                    WHEN 8 THEN '同义替换：important 在学术写作中可替换为哪些词？'
                    ELSE '阅读判断：题干中的“not true”应如何防止反向误判？'
                    END
            ELSE
                CASE MOD(s.n, 10)
                    WHEN 0 THEN '政治主观题：新发展理念五点是否需要逐条展开到材料层？'
                    WHEN 1 THEN '考研英语：作者态度题为何不能只看形容词？'
                    WHEN 2 THEN '教育学：形成性评价在课堂中如何落地执行？'
                    WHEN 3 THEN '专业课：技术接受模型中的知觉易用性如何定义？'
                    WHEN 4 THEN '复试问答：如何在1分钟内说清研究问题与方法？'
                    WHEN 5 THEN '英语翻译：制度创新与人才支撑如何并列表达更自然？'
                    WHEN 6 THEN '政治材料题：如何从材料中抽取理论关键词？'
                    WHEN 7 THEN '教育综合：课堂观察指标应如何分层记录？'
                    WHEN 8 THEN '专业术语：学习分析与教育评价的边界是什么？'
                    ELSE '复试礼仪：追问环节回答偏题后应如何回收主线？'
                    END
            END
    ) AS question_text,
    CASE u.preset
        WHEN 'CUSTOM' THEN
            CASE MOD(s.n, 6)
                WHEN 0 THEN '只写了结果，没有推导过程。'
                WHEN 1 THEN '把已知条件当成结论直接使用。'
                WHEN 2 THEN '忽略了题干中的限定词“至少/不超过”。'
                WHEN 3 THEN '公式套用正确，但单位换算遗漏。'
                WHEN 4 THEN '只给观点，没有依据。'
                ELSE '语法和逻辑连接不完整。'
                END
        WHEN 'CET' THEN
            CASE MOD(s.n, 6)
                WHEN 0 THEN '按直觉选项，未回原文定位。'
                WHEN 1 THEN '忽略转折词，抓错信息重点。'
                WHEN 2 THEN '翻译逐词直译，搭配不地道。'
                WHEN 3 THEN '作文模板堆叠，缺少具体论证。'
                WHEN 4 THEN '长难句断句错误。'
                ELSE '关键词同义替换不准确。'
                END
        ELSE
            CASE MOD(s.n, 6)
                WHEN 0 THEN '只写定义，没有结合材料。'
                WHEN 1 THEN '观点正确但论证链条断裂。'
                WHEN 2 THEN '忽略题目限定范围，答题发散。'
                WHEN 3 THEN '术语使用混淆。'
                WHEN 4 THEN '复试回答只讲经历，缺少方法。'
                ELSE '中英文表达切换不顺。'
                END
        END AS wrong_answer,
    CASE u.preset
        WHEN 'CUSTOM' THEN
            '正确答案：先定位考点与约束条件，再给分步推导，最后校验边界与单位；主观题补充“观点+依据+结论”。'
        WHEN 'CET' THEN
            '正确答案：回原文定位证据句，优先处理转折与因果；翻译使用高频搭配；写作采用“立场-论证-建议”结构。'
        ELSE
            '正确答案：理论定义要准确，材料映射要具体，结论回扣题干；复试回答保持“问题-方法-结果”三段结构。'
        END AS correct_answer,
    CASE u.preset
        WHEN 'CUSTOM' THEN
            CASE MOD(s.n, 8)
                WHEN 0 THEN '数学-函数最值'
                WHEN 1 THEN '数学-概率统计'
                WHEN 2 THEN '语文-阅读论证'
                WHEN 3 THEN '物理-运动学'
                WHEN 4 THEN '化学-离子方程'
                WHEN 5 THEN '英语-翻译句式'
                WHEN 6 THEN '历史-比较分析'
                ELSE '学习方法-复盘'
                END
        WHEN 'CET' THEN
            CASE MOD(s.n, 8)
                WHEN 0 THEN '阅读-主旨态度'
                WHEN 1 THEN '听力-细节定位'
                WHEN 2 THEN '翻译-高频搭配'
                WHEN 3 THEN '写作-结构组织'
                WHEN 4 THEN '语法-连接逻辑'
                WHEN 5 THEN '阅读-段落匹配'
                WHEN 6 THEN '语法-长难句'
                ELSE '词汇-同义替换'
                END
        ELSE
            CASE MOD(s.n, 8)
                WHEN 0 THEN '政治-主观题'
                WHEN 1 THEN '英语-态度题'
                WHEN 2 THEN '教育学-评价理论'
                WHEN 3 THEN '专业课-技术接受模型'
                WHEN 4 THEN '复试-口语表达'
                WHEN 5 THEN '英语-翻译表达'
                WHEN 6 THEN '政治-材料映射'
                ELSE '专业课-术语辨析'
                END
        END AS knowledge_tag,
    1 + MOD(s.n, 5) AS priority,
    CONCAT('复盘建议：', CASE MOD(s.n, 4) WHEN 0 THEN '当天二刷同类题' WHEN 1 THEN '整理错因卡片' WHEN 2 THEN '补一组变式题' ELSE '口头复述正确思路' END) AS note,
    IF(MOD(s.n, 4) = 0, 1, 0) AS cleaned_by_ai,
    CASE WHEN MOD(s.n, 4) = 0 THEN 76 + MOD(s.n, 20) ELSE NULL END AS clean_confidence,
    1 + MOD(s.n, 4) AS error_count,
    TIMESTAMP('2026-01-04 08:00:00') + INTERVAL (u.slot * 260 + s.n) MINUTE AS created_at,
    TIMESTAMP('2026-03-10 08:00:00') + INTERVAL (u.slot * 260 + s.n) MINUTE AS updated_at
FROM (
         SELECT 1 AS slot, 1 AS user_id, 101 AS space_id, 'CUSTOM' AS preset
         UNION ALL SELECT 2, 1, 201, 'CET'
         UNION ALL SELECT 3, 1, 301, 'POSTGRAD'
     ) u
         JOIN tmp_seq_1_1000 s ON s.n <= 60;

-- 4.5 知识点掌握度：216 条（demo 用户 * 3 空间 * 72；user_id + knowledge_tag 唯一）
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
         JOIN tmp_seq_1_1000 s ON s.n <= 72;

-- 4.6 推荐题单：720 条（demo 用户 * 3 空间 * 240）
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
                WHEN 0 THEN '请完成一题函数最值变式，并解释“配方法”和“顶点法”的差异。'
                WHEN 1 THEN '请完成集合与概率综合题，重点标注“至少/至多”对应逻辑。'
                WHEN 2 THEN '请阅读一段议论文并写出三句证据链总结。'
                WHEN 3 THEN '请完成一道匀变速运动题并给出单位检验过程。'
                WHEN 4 THEN '请独立书写离子方程式并说明电荷守恒检查步骤。'
                WHEN 5 THEN '请将两句中文因果句翻译为英文并做同义改写。'
                WHEN 6 THEN '请用对比表整理两次历史事件的“背景-措施-影响”。'
                ELSE '请用3分钟口述“今日复盘：错因、改法、明日行动”。'
                END
        WHEN 'CET' THEN
            CASE MOD(s.n, 8)
                WHEN 0 THEN '阅读专项：完成主旨题3道，并标出每题证据句。'
                WHEN 1 THEN '听力专项：完成细节题训练，并记录转折词后的信息。'
                WHEN 2 THEN '翻译专项：完成“教育数字化”主题句组翻译。'
                WHEN 3 THEN '写作专项：完成“志愿服务”议论文首段与结尾段。'
                WHEN 4 THEN '词汇专项：整理10组高频同义替换并造句。'
                WHEN 5 THEN '语法专项：完成长难句拆分训练5句。'
                WHEN 6 THEN '阅读专项：完成段落匹配并写出定位关键词。'
                ELSE '综合专项：做一套小卷并按题型复盘。'
                END
        ELSE
            CASE MOD(s.n, 8)
                WHEN 0 THEN '政治专项：写一题“新发展理念”主观题完整答案。'
                WHEN 1 THEN '考研英语：完成态度题训练并标注情感词。'
                WHEN 2 THEN '教育学：对比形成性评价与终结性评价的应用场景。'
                WHEN 3 THEN '专业课：完成技术接受模型案例分析一题。'
                WHEN 4 THEN '复试专项：录音1分钟自我介绍并自评。'
                WHEN 5 THEN '翻译专项：完成“高质量发展”相关句群翻译。'
                WHEN 6 THEN '政治专项：做一题材料分析并抽取理论关键词。'
                ELSE '专业术语：整理5个高频术语并给出定义与例子。'
                END
        END AS question_text,
    CASE u.preset
        WHEN 'CUSTOM' THEN CONCAT('通用学习-弱项-', LPAD(MOD(s.n, 18) + 1, 2, '0'))
        WHEN 'CET' THEN CONCAT('四六级-弱项-', LPAD(MOD(s.n, 18) + 1, 2, '0'))
        ELSE CONCAT('考研-弱项-', LPAD(MOD(s.n, 18) + 1, 2, '0'))
        END AS knowledge_tag,
    CONCAT(
            '推荐理由：近两周该类题错误率偏高（第',
            MOD(s.n, 3) + 1,
            '层优先级），建议采用“先限时作答，再错因复盘”的流程。'
    ) AS reason,
    CASE
        WHEN MOD(s.n, 4) = 0 THEN '参考思路：先定题型与目标，再写核心步骤，最后回到题干验证是否完整作答。'
        WHEN MOD(s.n, 4) = 1 THEN '参考思路：先找证据句，再组织表达，避免只给结论。'
        ELSE NULL
        END AS answer_text,
    1 + MOD(s.n, 5) AS priority,
    TIMESTAMP('2026-01-06 08:00:00') + INTERVAL (u.slot * 300 + s.n) MINUTE AS created_at
FROM (
         SELECT 1 AS slot, 1 AS user_id, 101 AS space_id, 'CUSTOM' AS preset
         UNION ALL SELECT 2, 1, 201, 'CET'
         UNION ALL SELECT 3, 1, 301, 'POSTGRAD'
     ) u
         JOIN tmp_seq_1_1000 s ON s.n <= 240;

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

DROP TEMPORARY TABLE IF EXISTS tmp_seq_1_1000;
