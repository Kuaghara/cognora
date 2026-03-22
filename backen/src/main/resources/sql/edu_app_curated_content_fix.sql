-- ============================================================
-- Curated content fix script for root test account (user_id = 3)
-- 1) cleanup dirty newline markers
-- 2) rewrite CET / POSTGRAD content
-- 3) append long-form reading appendix
-- ============================================================

SET NAMES utf8mb4;

-- Step 1: cleanup dirty newline markers
UPDATE space_curated_content c
JOIN learning_spaces s ON s.id = c.space_id
SET c.content = REPLACE(
    REPLACE(
        REPLACE(
            REPLACE(c.content, '\\r\\n', '\n'),
        '\\n', '\n'),
    '/n', '\n'),
'\r\n', '\n')
WHERE s.user_id = 3;

-- Step 2: rewrite CET content
UPDATE space_curated_content c
JOIN learning_spaces s ON s.id = c.space_id
SET
    c.summary = CASE
        WHEN c.category = '词汇' THEN '词汇通关资料：提供冲刺节奏、执行模板和复盘口径。'
        WHEN c.category = '听力' THEN '听力通关资料：覆盖精听步骤、误区修正与提分动作。'
        WHEN c.category = '阅读' THEN '阅读通关资料：强调定位提速、证据句回查和限时训练。'
        WHEN c.category = '写作' THEN '写作通关资料：提供结构模板、替换表达与输出校验。'
        WHEN c.category = '模考' THEN '模考通关资料：关注整套限时、复盘优先级与收口策略。'
        ELSE '四六级通关资料：可执行、可复盘、可量化的冲刺方法。'
    END,
    c.content = CONCAT(
        '【', c.title, '】', '\n',
        '定位说明：本资料用于四六级冲刺阶段，目标是把每天训练转换为可见分数提升，而不是只完成打卡。', '\n', '\n',
        '一、核心策略', '\n',
        CASE
            WHEN c.category = '词汇' THEN '词汇分三层推进：核心高频词、场景词组、写作替换词。每天执行“新词输入+旧词回收+输出造句”三步。'
            WHEN c.category = '听力' THEN '听力采用“预判-首听抓主旨-二听抓细节-复述纠音”四步法，重点记录连读、弱读、数字和地名误听。'
            WHEN c.category = '阅读' THEN '阅读优先做题干定位，再回文找证据句，最后核对同义替换，避免逐词阅读导致超时。'
            WHEN c.category = '写作' THEN '写作按“开头立场句-中段论证句-结尾升华句”拆分模板，每次至少替换两组表达。'
            WHEN c.category = '模考' THEN '模考必须整套限时，复盘按“可救分项优先”排序，先修正前三个高价值错误。'
            ELSE '按固定节奏推进训练，保证每次练习都留下可复盘证据。'
        END, '\n', '\n',
        '二、当日执行模板', '\n',
        '1) 训练前：3分钟写下题量、正确率、用时上限。', '\n',
        '2) 训练中：只记录影响得分的关键错误。', '\n',
        '3) 训练后：写“错误原因-修正动作-再次验证时间”三联记录。', '\n', '\n',
        '三、周度复盘模板', '\n',
        '周一到周五做单项强化，周末做整套模拟；每周至少输出一次错题清单与高频表达清单。', '\n',
        '复盘固定回答三件事：重复错误是什么、下周如何压缩它、哪些动作最稳定有效。', '\n', '\n',
        '四、常见误区与修正', '\n',
        '误区一：只做题不复盘；误区二：复盘只记答案不记原因；误区三：计划过满导致中断。', '\n',
        '修正原则：保持“每天可完成”优先于“偶尔高强度”，用稳定连续性换取真实提分。'
    ),
    c.updated_at = NOW(6)
WHERE s.user_id = 3
  AND s.preset_type = 'CET';

-- Step 3: rewrite POSTGRAD content
UPDATE space_curated_content c
JOIN learning_spaces s ON s.id = c.space_id
SET
    c.summary = CASE
        WHEN c.category = '初试规划' THEN '初试规划资料：拆解阶段目标、日计划节奏与评估口径。'
        WHEN c.category = '复试准备' THEN '复试准备资料：覆盖材料清单、问答框架与演练复盘。'
        WHEN c.category = '政治提分' THEN '政治提分资料：强调关键词背诵、题目反证与错因回收。'
        WHEN c.category = '院校信息卡' THEN '院校信息卡：统一整理招生、报录、复试与风险备选。'
        WHEN c.category = '经验方法' THEN '经验方法资料：提炼可迁移原则，避免机械照抄路径。'
        ELSE '考研上岸经验：面向冲刺阶段的执行方案与复盘闭环。'
    END,
    c.content = CONCAT(
        '【', c.title, '】', '\n',
        '定位说明：这是一条面向考研冲刺阶段的实操资料，重点不是“看懂”，而是“可执行、可复盘、可迭代”。', '\n', '\n',
        '一、核心策略', '\n',
        CASE
            WHEN c.category = '初试规划' THEN '初试按“输入-输出-回收”三段推进：白天输入，晚上限时输出，睡前回收错因与次日任务。'
            WHEN c.category = '复试准备' THEN '复试拆成四条线：自我介绍、项目问答、专业热点、英文问答。每条线都建立模板并周更。'
            WHEN c.category = '政治提分' THEN '政治先背框架后背细节，每次背诵必须绑定题目做反证，确保记忆能迁移到做题。'
            WHEN c.category = '院校信息卡' THEN '院校卡先对齐招生简章与参考书，再核对近三年分数线与报录比，形成风险-机会-备选三栏。'
            WHEN c.category = '经验方法' THEN '经验迁移不照抄作息，要抽取时间块、复盘方式、纠错机制三类可迁移原则。'
            ELSE '按目标分值倒推任务，把每一天都变成可验证的推进单元。'
        END, '\n', '\n',
        '二、日计划建议', '\n',
        '1) 上午：输入型任务（精读、背诵、框架整理）。', '\n',
        '2) 下午：输出型任务（真题、限时训练、口述复盘）。', '\n',
        '3) 晚间：错题回看与次日任务拆分。', '\n', '\n',
        '三、结果评估标准', '\n',
        '标准一：当日完成率是否达到80%以上。', '\n',
        '标准二：是否能说清前三个高频错误及其根因。', '\n',
        '标准三：是否形成可直接执行的次日任务清单。', '\n', '\n',
        '四、执行提醒', '\n',
        '先完成一项可量化动作（如真题1套、背诵40分钟、复盘20条错题），再扩展其余任务。', '\n',
        '连续三天后再调整强度，不要当天受挫当天重排全局计划。'
    ),
    c.updated_at = NOW(6)
WHERE s.user_id = 3
  AND s.preset_type = 'POSTGRAD';

-- Step 4: normalize newline markers again after rewrite
UPDATE space_curated_content c
JOIN learning_spaces s ON s.id = c.space_id
SET c.content = REPLACE(
    REPLACE(
        REPLACE(
            REPLACE(c.content, '\\r\\n', '\n'),
        '\\n', '\n'),
    '/n', '\n'),
'\r\n', '\n')
WHERE s.user_id = 3;

-- Step 5: append long-form reading appendix
UPDATE space_curated_content c
JOIN learning_spaces s ON s.id = c.space_id
SET c.content = CONCAT(
    c.content,
    '\n', '\n',
    '五、7天执行样例', '\n',
    '第1天：只做最小动作，目标是建立连续性（例如完成1个核心任务并记录1条复盘）。', '\n',
    '第2天：在不增加总时长前提下提升质量，重点检查昨天错误是否复现。', '\n',
    '第3天：加入一次限时训练，验证输出稳定性，并记录超时或卡顿节点。', '\n',
    '第4天：回看前三天数据，保留有效动作，剔除低收益步骤。', '\n',
    '第5天：强化薄弱环节，优先处理重复错误，不盲目新增任务。', '\n',
    '第6天：执行一次完整闭环（计划-执行-复盘-次日修正）。', '\n',
    '第7天：做周总结，沉淀“继续做/停止做/下周新增”三栏结论。', '\n', '\n',
    '六、阅读后立即可执行动作', '\n',
    '现在写下今天的三项任务，每项都必须可量化、可验证、可在当天收尾。', '\n',
    '任务完成后按“完成量、错误点、改进动作”记录三行复盘，作为明天输入。'
)
WHERE s.user_id = 3
  AND CHAR_LENGTH(c.content) < 900;

-- Step 6: final newline guard
UPDATE space_curated_content c
JOIN learning_spaces s ON s.id = c.space_id
SET c.content = REPLACE(
    REPLACE(
        REPLACE(
            REPLACE(c.content, '\\r\\n', '\n'),
        '\\n', '\n'),
    '/n', '\n'),
'\r\n', '\n')
WHERE s.user_id = 3;
