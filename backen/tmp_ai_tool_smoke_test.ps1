[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$ErrorActionPreference = 'Stop'

$baseUrl = 'http://127.0.0.1:8080'
$userId = 1
$suffix = (Get-Date).ToString('yyyyMMddHHmmss')
$planDate = '2026-04-18'
$tempGoal = "联调测试目标-$suffix"
$tempExamDate = '2026-11-11'
$planTitleA = "联调测试计划A-$suffix"
$planTitleB = "联调测试计划B-$suffix"

function Invoke-JsonApi {
    param(
        [string]$Method,
        [string]$Url,
        [hashtable]$Headers = @{},
        [object]$Body = $null
    )
    $params = @{
        Uri = $Url
        Method = $Method
        Headers = $Headers
        UseBasicParsing = $true
    }
    if ($null -ne $Body) {
        $params.ContentType = 'application/json; charset=utf-8'
        $params.Body = ($Body | ConvertTo-Json -Depth 8 -Compress)
    }
    $resp = Invoke-WebRequest @params
    return ($resp.Content | ConvertFrom-Json)
}

function Assert-TraceSuccess {
    param(
        [object]$ChatData,
        [string]$Agent
    )
    $trace = @($ChatData.agentsTrace | Where-Object { $_.agent -eq $Agent }) | Select-Object -Last 1
    if (-not $trace) {
        throw "未找到工具轨迹: $Agent"
    }
    if ($trace.status -notin @('SUCCESS', 'PARTIAL')) {
        throw "工具未成功: $Agent => $($trace.status) / $($trace.message)"
    }
    return $trace
}

function Find-NewItems {
    param(
        [array]$Before,
        [array]$After
    )
    $beforeIds = @($Before | ForEach-Object { [int64]$_.id })
    return @($After | Where-Object { $beforeIds -notcontains [int64]$_.id })
}

function Add-TestResult {
    param(
        [ref]$Summary,
        [string]$Name,
        [bool]$Passed,
        [string]$Detail
    )
    $Summary.Value.tests += [ordered]@{
        name = $Name
        passed = $Passed
        detail = $Detail
    }
}

$login = Invoke-WebRequest -Uri "$baseUrl/api/auth/login" -Method Post -ContentType 'application/json; charset=utf-8' -Body '{"username":"demo","password":"password"}' -UseBasicParsing
$token = $login.Headers['X-Session-Token']
if ([string]::IsNullOrWhiteSpace($token)) { throw '登录成功但未返回会话令牌' }
$headers = @{ 'X-Session-Token' = $token }

$summary = [ordered]@{
    timestamp = (Get-Date).ToString('s')
    baseUrl = $baseUrl
    userId = $userId
    currentSpace = $null
    precheck = [ordered]@{}
    tests = @()
}

$currentSpace = (Invoke-JsonApi -Method Get -Url "$baseUrl/api/spaces/current?userId=$userId" -Headers $headers).data
$summary.currentSpace = [ordered]@{
    id = $currentSpace.id
    name = $currentSpace.name
    goal = $currentSpace.goal
    examDate = $currentSpace.examDate
}

$wrongbook = (Invoke-JsonApi -Method Get -Url "$baseUrl/api/wrongbook?userId=$userId" -Headers $headers).data
$tags = (Invoke-JsonApi -Method Get -Url "$baseUrl/api/knowledge-tags?userId=$userId" -Headers $headers).data
$reciteBefore = (Invoke-JsonApi -Method Get -Url "$baseUrl/api/recite/articles?userId=$userId" -Headers $headers).data
$recommendBefore = (Invoke-JsonApi -Method Get -Url "$baseUrl/api/recommendations?userId=$userId" -Headers $headers).data
$weekStart = '2026-03-31'
$plansWeekBefore = (Invoke-JsonApi -Method Get -Url "$baseUrl/api/plans/week?userId=$userId&weekStart=$weekStart" -Headers $headers).data.tasks
$plansDayBefore = (Invoke-JsonApi -Method Get -Url "$baseUrl/api/plans/day?userId=$userId&date=$planDate" -Headers $headers).data

$summary.precheck = [ordered]@{
    wrongbookCount = @($wrongbook).Count
    knowledgeTagCount = @($tags).Count
    reciteArticleCount = @($reciteBefore).Count
    recommendationCount = @($recommendBefore).Count
    weekPlanCount = @($plansWeekBefore).Count
    planDayCount = @($plansDayBefore).Count
}

$cleanupReciteIds = New-Object System.Collections.Generic.List[long]
$cleanupRecommendationIds = New-Object System.Collections.Generic.List[long]

try {
    $chat1 = (Invoke-JsonApi -Method Post -Url "$baseUrl/api/assistant/chat" -Headers $headers -Body @{
        userId = $userId
        message = '帮我看看这周计划'
        persistHistory = $false
        useStoredHistory = $false
    }).data
    $trace1 = Assert-TraceSuccess -ChatData $chat1 -Agent 'plan_query_tool'
    Add-TestResult ([ref]$summary) 'plan_query_tool' $true $trace1.message

    $chat2 = (Invoke-JsonApi -Method Post -Url "$baseUrl/api/assistant/chat" -Headers $headers -Body @{
        userId = $userId
        message = '帮我看一下错题本'
        persistHistory = $false
        useStoredHistory = $false
    }).data
    $trace2 = Assert-TraceSuccess -ChatData $chat2 -Agent 'wrongbook_query_tool'
    Add-TestResult ([ref]$summary) 'wrongbook_query_tool' $true $trace2.message

    $chat3 = (Invoke-JsonApi -Method Post -Url "$baseUrl/api/assistant/chat" -Headers $headers -Body @{
        userId = $userId
        message = "请把$planTitleA写入计划，日期$planDate"
        persistHistory = $false
        useStoredHistory = $false
    }).data
    $trace3 = Assert-TraceSuccess -ChatData $chat3 -Agent 'plan_create_tool'
    $plansDayAfterCreate = (Invoke-JsonApi -Method Get -Url "$baseUrl/api/plans/day?userId=$userId&date=$planDate" -Headers $headers).data
    $createdPlan = @($plansDayAfterCreate | Where-Object { $_.title -eq $planTitleA }) | Select-Object -First 1
    if (-not $createdPlan) { throw "未找到创建后的计划: $planTitleA" }
    Add-TestResult ([ref]$summary) 'plan_create_tool' $true "planId=$($createdPlan.id)"

    $chat4 = (Invoke-JsonApi -Method Post -Url "$baseUrl/api/assistant/chat" -Headers $headers -Body @{
        userId = $userId
        message = "请把$planTitleA改成$planTitleB，并标记为已完成"
        persistHistory = $false
        useStoredHistory = $false
    }).data
    $trace4 = Assert-TraceSuccess -ChatData $chat4 -Agent 'plan_update_tool'
    $plansDayAfterUpdate = (Invoke-JsonApi -Method Get -Url "$baseUrl/api/plans/day?userId=$userId&date=$planDate" -Headers $headers).data
    $updatedPlan = @($plansDayAfterUpdate | Where-Object { $_.title -eq $planTitleB -and $_.status -eq 'COMPLETED' }) | Select-Object -First 1
    if (-not $updatedPlan) { throw "未找到更新后的计划: $planTitleB" }
    Add-TestResult ([ref]$summary) 'plan_update_tool' $true "planId=$($updatedPlan.id) status=$($updatedPlan.status)"

    $chat5 = (Invoke-JsonApi -Method Post -Url "$baseUrl/api/assistant/chat" -Headers $headers -Body @{
        userId = $userId
        message = "请删除计划$planTitleB"
        persistHistory = $false
        useStoredHistory = $false
    }).data
    $trace5 = Assert-TraceSuccess -ChatData $chat5 -Agent 'plan_delete_tool'
    $plansDayAfterDelete = (Invoke-JsonApi -Method Get -Url "$baseUrl/api/plans/day?userId=$userId&date=$planDate" -Headers $headers).data
    $deletedPlan = @($plansDayAfterDelete | Where-Object { $_.title -eq $planTitleB }) | Select-Object -First 1
    if ($deletedPlan) { throw "计划删除后仍存在: $planTitleB" }
    Add-TestResult ([ref]$summary) 'plan_delete_tool' $true $trace5.message

    $chat6 = (Invoke-JsonApi -Method Post -Url "$baseUrl/api/assistant/chat" -Headers $headers -Body @{
        userId = $userId
        message = "我的目标是$tempGoal，目标日$tempExamDate"
        persistHistory = $false
        useStoredHistory = $false
    }).data
    $trace6 = Assert-TraceSuccess -ChatData $chat6 -Agent 'target_date_update_tool'
    $spaceAfterTarget = (Invoke-JsonApi -Method Get -Url "$baseUrl/api/spaces/current?userId=$userId" -Headers $headers).data
    if ($spaceAfterTarget.goal -ne $tempGoal -or $spaceAfterTarget.examDate -ne $tempExamDate) {
        throw "目标更新未生效: goal=$($spaceAfterTarget.goal) examDate=$($spaceAfterTarget.examDate)"
    }
    Add-TestResult ([ref]$summary) 'target_date_update_tool' $true "spaceId=$($spaceAfterTarget.id)"

    $chat7 = (Invoke-JsonApi -Method Post -Url "$baseUrl/api/assistant/chat" -Headers $headers -Body @{
        userId = $userId
        message = '给我生成一篇考研英语背诵文章'
        persistHistory = $false
        useStoredHistory = $false
    }).data
    $trace7 = Assert-TraceSuccess -ChatData $chat7 -Agent 'recite_article_create_tool'
    $reciteAfter = (Invoke-JsonApi -Method Get -Url "$baseUrl/api/recite/articles?userId=$userId" -Headers $headers).data
    $newRecites = @(Find-NewItems -Before $reciteBefore -After $reciteAfter)
    if (@($newRecites).Count -lt 1) { throw '未检测到新增背诵文章' }
    $newRecites | ForEach-Object { [void]$cleanupReciteIds.Add([int64]$_.id) }
    Add-TestResult ([ref]$summary) 'recite_article_create_tool' $true ("newIds=" + (($newRecites | ForEach-Object { $_.id }) -join ','))

    $chat8 = (Invoke-JsonApi -Method Post -Url "$baseUrl/api/assistant/chat" -Headers $headers -Body @{
        userId = $userId
        message = '根据我最近错题生成推荐题'
        persistHistory = $false
        useStoredHistory = $false
    }).data
    $trace8 = Assert-TraceSuccess -ChatData $chat8 -Agent 'recommendation_generate_tool'
    $recommendAfter = (Invoke-JsonApi -Method Get -Url "$baseUrl/api/recommendations?userId=$userId" -Headers $headers).data
    $newRecommendations = @(Find-NewItems -Before $recommendBefore -After $recommendAfter)
    if (@($newRecommendations).Count -lt 1) { throw '未检测到新增推荐题' }
    $newRecommendations | ForEach-Object { [void]$cleanupRecommendationIds.Add([int64]$_.id) }
    Add-TestResult ([ref]$summary) 'recommendation_generate_tool' $true ("newIds=" + (($newRecommendations | ForEach-Object { $_.id }) -join ','))
}
catch {
    Add-TestResult ([ref]$summary) 'smoke_test_runtime' $false $_.Exception.Message
}
finally {
    foreach ($rid in $cleanupRecommendationIds) {
        try { Invoke-JsonApi -Method Delete -Url "$baseUrl/api/recommendations/$rid?userId=$userId" -Headers $headers | Out-Null } catch {}
    }
    foreach ($aid in $cleanupReciteIds) {
        try { Invoke-JsonApi -Method Delete -Url "$baseUrl/api/recite/articles/$aid?userId=$userId" -Headers $headers | Out-Null } catch {}
    }
    try {
        Invoke-JsonApi -Method Put -Url "$baseUrl/api/spaces/$($currentSpace.id)" -Headers $headers -Body @{
            userId = $userId
            name = $currentSpace.name
            goal = $currentSpace.goal
            examDate = $currentSpace.examDate
        } | Out-Null
    } catch {}
}

$summaryPath = Join-Path $PSScriptRoot 'ai_tool_smoke_test_summary.json'
$summary | ConvertTo-Json -Depth 8 | Set-Content -Path $summaryPath -Encoding UTF8
$summary | ConvertTo-Json -Depth 8
