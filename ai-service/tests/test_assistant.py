"""Tests for AssistantService: ExecuteTurn 3 modes, 4-loop cap, dedup, and features."""

from __future__ import annotations

import json

from app.assistant import (
    ApprovalDecision,
    ApprovalOutcomeIn,
    AssistantService,
    ChatTurnMsg,
    CorrectTextIn,
    ExecuteTurnIn,
    InterpretReportIn,
    QuickReaderIn,
    RecommendIn,
    SpaceInput,
    TextKind,
    TurnMode,
    select_tools,
)
from app.assistant.fake import FakeToolCaller
from app.harness.events import EventKind
from app.providers.fake import FakeChatProvider
from app.providers.openai_compat import _serialize_msg
from app.providers.types import ChatResponse, TokenUsage, ToolCall


async def test_execute_turn_new_message_tool_dedup_and_reasoning_passthrough() -> None:
    provider = FakeChatProvider(
        responses=[
            ChatResponse(
                content="",
                model="deepseek-flash",
                reasoning_content="check plans first",
                tool_calls=(
                    ToolCall("c1", "plan_query", '{"range":"THIS_WEEK"}'),
                    ToolCall("c2", "plan_query", '{"range":"THIS_WEEK"}'),
                ),
                usage=TokenUsage(input_tokens=40, output_tokens=10, cache_hit_tokens=30),
            ),
            ChatResponse(
                content="本周计划已查到。",
                model="deepseek-flash",
                usage=TokenUsage(input_tokens=60, output_tokens=15, cache_hit_tokens=50),
            ),
        ]
    )
    caller = FakeToolCaller()
    svc = AssistantService(provider, tool_caller=caller)
    req = ExecuteTurnIn(
        request_id="req-1",
        conversation_id="conv-1",
        run_id="run-1",
        turn_mode=TurnMode.NEW_MESSAGE,
        space_context=SpaceInput(public_id="spc_1", display_name="考研", template_type="KAOYAN"),
        user_input="帮我查一下本周学习计划",
    )
    events = [e async for e in svc.execute_turn(req, user_id="usr_1")]
    kinds = [e.event for e in events]
    assert kinds[0] is EventKind.START
    assert EventKind.TOOL_CALL in kinds
    assert EventKind.TOOL_RESULT in kinds
    assert kinds[-2] is EventKind.FINAL
    assert kinds[-1] is EventKind.DONE
    assert len(caller.calls) == 1  # local dict dedup prevented duplicate remote RPC
    final_evt = events[-2]
    assert final_evt.input_tokens == 100
    assert final_evt.cache_hit_tokens == 80
    # Verify reasoning_content preserved on 2nd LLM turn + heavy thinking config
    assert provider.requests[0].thinking is True
    assert provider.requests[0].max_tokens == 8192
    second_msgs = provider.requests[1].messages
    assistant_turn = [m for m in second_msgs if m.tool_calls]
    assert assistant_turn and assistant_turn[0].reasoning_content == "check plans first"


async def test_execute_turn_approval_summary_injects_zero_tools() -> None:
    provider = FakeChatProvider(
        responses=[ChatResponse(content="你的新计划已创建完成。", model="deepseek-flash")]
    )
    svc = AssistantService(provider)
    req = ExecuteTurnIn(
        request_id="req-2",
        run_id="run-2",
        turn_mode=TurnMode.APPROVAL_SUMMARY,
        approval_outcome=ApprovalOutcomeIn(
            sequence_no=1,
            tool_name="plan_generate",
            decision=ApprovalDecision.APPROVED,
            result_json='{"planPublicId":"pln_1"}',
        ),
    )
    events = [e async for e in svc.execute_turn(req)]
    assert provider.requests[0].tools == ()
    assert provider.requests[0].thinking is False
    assert provider.requests[0].max_tokens == 4096
    assert events[-2].event is EventKind.FINAL
    assert events[-1].event is EventKind.DONE


async def test_execute_turn_pause_and_resume_input_and_4_loop_cap() -> None:
    # 1. Approval pause on plan_generate
    p_appr = FakeChatProvider(
        responses=[
            ChatResponse(
                content="",
                model="deepseek-flash",
                tool_calls=(
                    ToolCall(
                        "c1",
                        "plan_generate",
                        '{"goal":"高数冲刺","dateRange":14,"taskCountPerDay":2,"durationMinutes":45}',
                    ),
                ),
            )
        ]
    )
    svc_appr = AssistantService(p_appr)
    evts = [
        e
        async for e in svc_appr.execute_turn(
            ExecuteTurnIn(
                request_id="req-3",
                run_id="run-3",
                turn_mode=TurnMode.NEW_MESSAGE,
                user_input="帮我制定计划",
            )
        )
    ]
    assert evts[-1].event is EventKind.INPUT_REQUIRED
    assert evts[-1].field == "APPROVAL"
    assert json.loads(evts[-1].result_json)["approvalRequired"] is True

    # 2. RESUME_INPUT carries tools and completes
    p_res = FakeChatProvider(
        responses=[ChatResponse(content="收到, 按每天2小时安排。", model="deepseek-flash")]
    )
    evts_res = [
        e
        async for e in AssistantService(p_res).execute_turn(
            ExecuteTurnIn(
                request_id="req-4",
                run_id="run-4",
                turn_mode=TurnMode.RESUME_INPUT,
                pending_input_prompt="每天可以学多久?",
                user_input="每天2小时, 帮我查计划",
            )
        )
    ]
    assert len(p_res.requests[0].tools) >= 1
    assert p_res.requests[0].thinking is True
    assert p_res.requests[0].max_tokens == 8192
    assert evts_res[-1].event is EventKind.DONE

    # 3. Hard 4-loop cap followed by tool-less synthesis turn
    endless = FakeChatProvider(
        handler=lambda req: (
            ChatResponse(content="已汇总 4 次工具结果。", model="deepseek-flash")
            if not req.tools
            else ChatResponse(
                content="",
                model="deepseek-flash",
                tool_calls=(ToolCall(f"c{len(req.messages)}", "plan_query", '{"range":"ALL"}'),),
            )
        )
    )
    evts_cap = [
        e
        async for e in AssistantService(endless, tool_caller=FakeToolCaller()).execute_turn(
            ExecuteTurnIn(
                request_id="req-5",
                run_id="run-5",
                turn_mode=TurnMode.NEW_MESSAGE,
                user_input="查计划",
            )
        )
    ]
    tool_events = [e for e in evts_cap if e.event is EventKind.TOOL_CALL]
    assert len(tool_events) == 4
    assert len(endless.requests) == 5
    assert endless.requests[-1].tools == ()
    final_cap = next(e for e in evts_cap if e.event is EventKind.FINAL)
    assert json.loads(final_cap.result_json)["reply"] == "已汇总 4 次工具结果。"
    assert evts_cap[-1].event is EventKind.DONE

    # 4. Forbidden high-risk writes never exposed
    names = {t.name for t in select_tools(TurnMode.NEW_MESSAGE, "制定计划 删除计划")}
    assert "plan_create" not in names
    assert "plan_delete_confirm" not in names


async def test_stateless_features_report_recommend_quick_reader_and_correct() -> None:
    std = FakeChatProvider(
        responses=[
            ChatResponse(
                content=json.dumps(
                    {
                        "items": [
                            {
                                "question": "求极限 lim(x->0) sin(x)/x",
                                "answer_text": "1",
                                "knowledge_tags": ["极限"],
                                "reason": "基础重要极限",
                                "priority": 4,
                            }
                        ]
                    },
                    ensure_ascii=False,
                ),
                model="deepseek-flash",
            ),
            ChatResponse(content="这段话强调洛必达法则适用前提。", model="deepseek-flash"),
            ChatResponse(
                content=json.dumps(
                    {
                        "corrected_text": "已知函数 f(x) = x^2",
                        "corrections": [{"from": "己知", "to": "已知", "type": "TYPO"}],
                        "confidence": 0.90,
                    },
                    ensure_ascii=False,
                ),
                model="deepseek-flash",
            ),
            ChatResponse(
                content=json.dumps(
                    {
                        "corrected_text": "已知函数 f(x) = x^2",
                        "corrections": [{"from": "己知", "to": "已知", "type": "TYPO"}],
                        "confidence": 0.89,
                    },
                    ensure_ascii=False,
                ),
                model="deepseek-flash",
            ),
        ]
    )
    pro = FakeChatProvider(
        responses=[ChatResponse(content="本周完成率提升显著。", model="deepseek-flash")]
    )
    svc = AssistantService(std, pro_provider=pro)

    rep_evts = [
        e
        async for e in svc.interpret_report(
            InterpretReportIn(request_id="r-rep", report_json='{"tasksDone":12}')
        )
    ]
    assert rep_evts[-1].event is EventKind.DONE
    assert pro.requests and pro.requests[0].tools == ()
    assert pro.requests[0].thinking is False

    rec = await svc.generate_recommendations(
        RecommendIn(request_id="r-rec", knowledge_tags=["极限"], count=3)
    )
    assert len(rec.items) == 1
    assert rec.items[0].knowledge_tags == ["极限"]
    assert std.requests[0].thinking is False

    qr_evts = [
        e
        async for e in svc.quick_reader_chat(
            QuickReaderIn(
                request_id="r-qr",
                material_title="高等数学",
                selected_text="当极限为 0/0 型时可使用洛必达法则",
                action="EXPLAIN",
                question="还有什么前提?",
                history_messages=[
                    ChatTurnMsg(role="user", content="先概括"),
                    ChatTurnMsg(role="assistant", content="核心是 0/0 型"),
                ],
            )
        )
    ]
    assert qr_evts[-1].event is EventKind.DONE
    qr_msgs = "\n".join(m.content for m in std.requests[1].messages)
    assert "先概括" in qr_msgs and "核心是 0/0 型" in qr_msgs
    assert std.requests[1].tools == ()
    assert std.requests[1].thinking is False

    corr = await svc.correct_text(
        CorrectTextIn(
            request_id="r-cor", raw_text="己知函数 f(x) = x^2", text_kind=TextKind.QUESTION
        )
    )
    assert corr.corrected_text == "已知函数 f(x) = x^2"
    assert len(corr.corrections) == 1
    assert corr.needs_confirmation is False
    assert std.requests[2].thinking is False

    corr_low = await svc.correct_text(
        CorrectTextIn(
            request_id="r-cor-low", raw_text="己知函数 f(x) = x^2", text_kind=TextKind.QUESTION
        )
    )
    assert corr_low.needs_confirmation is True


def test_select_tools_report_and_split_plan_generate_intents() -> None:
    report_and_wrongbook = {
        t.name for t in select_tools(TurnMode.NEW_MESSAGE, "帮我看看最近一周的学习报告和薄弱知识点")
    }
    assert "report_query" in report_and_wrongbook
    assert "wrongbook_query" in report_and_wrongbook

    for prompt in ("学情趋势汇总", "查看本周报告", "show weekly report"):
        names = {t.name for t in select_tools(TurnMode.NEW_MESSAGE, prompt)}
        assert "report_query" in names

    split_plan = {
        t.name for t in select_tools(TurnMode.NEW_MESSAGE, "帮我生成一个3天的英语复习计划")
    }
    assert "plan_generate" in split_plan

    for prompt in (
        "制定一份冲刺学习计划",
        "做一份高数复习计划",
        "规划一下考前复习计划",
        "排一个5天英语计划",
        "create a 3-day review plan",
    ):
        names = {t.name for t in select_tools(TurnMode.NEW_MESSAGE, prompt)}
        assert "plan_generate" in names

    query_only = {t.name for t in select_tools(TurnMode.NEW_MESSAGE, "看看这周计划")}
    assert "plan_query" in query_only
    assert "plan_generate" not in query_only


async def test_resume_input_short_reply_retains_plan_generate_tool() -> None:
    provider = FakeChatProvider(
        responses=[
            ChatResponse(
                content="",
                model="deepseek-flash",
                tool_calls=(
                    ToolCall(
                        "c-plan",
                        "plan_generate",
                        '{"goal":"高数冲刺","dateRange":7,"taskCountPerDay":2,"durationMinutes":60}',
                    ),
                ),
            )
        ]
    )
    svc = AssistantService(provider)
    req = ExecuteTurnIn(
        request_id="req-resume-short",
        conversation_id="conv-resume",
        run_id="run-resume",
        turn_mode=TurnMode.RESUME_INPUT,
        pending_input_prompt="请问您希望学习计划覆盖几天\uff0c每天投入多久\uff1f",
        recent_messages=[
            ChatTurnMsg(role="user", content="帮我制定一个高数冲刺计划"),
            ChatTurnMsg(
                role="assistant",
                content="请问您希望学习计划覆盖几天\uff0c每天投入多久\uff1f",
            ),
        ],
        user_input="7天\uff0c每天2小时",
    )
    evts = [e async for e in svc.execute_turn(req, user_id="usr_resume")]
    tool_names = {t.name for t in provider.requests[0].tools}
    assert "plan_generate" in tool_names
    assert evts[-1].event is EventKind.INPUT_REQUIRED
    assert evts[-1].field == "APPROVAL"

    update_names = {
        t.name
        for t in select_tools(
            TurnMode.RESUME_INPUT,
            "改成下周五",
            pending_prompt="请问想把计划延期到哪天\uff1f",
            recent_texts=("帮我修改计划截止时间",),
        )
    }
    assert "plan_update" in update_names


async def test_thinking_mode_tool_call_preserves_empty_reasoning_content() -> None:
    provider = FakeChatProvider(
        responses=[
            ChatResponse(
                content="",
                model="deepseek-flash",
                reasoning_content=None,
                tool_calls=(ToolCall("c-empty-r", "plan_query", '{"range":"THIS_WEEK"}'),),
            ),
            ChatResponse(content="本周暂无计划。", model="deepseek-flash"),
        ]
    )
    svc = AssistantService(provider, tool_caller=FakeToolCaller())
    req = ExecuteTurnIn(
        request_id="req-empty-reason",
        conversation_id="conv-er",
        run_id="run-er",
        turn_mode=TurnMode.NEW_MESSAGE,
        user_input="查一下本周计划",
    )
    evts = [e async for e in svc.execute_turn(req, user_id="usr_er")]
    assert evts[-1].event is EventKind.DONE
    assert len(provider.requests) == 2
    assistant_msgs = [m for m in provider.requests[1].messages if m.tool_calls]
    assert len(assistant_msgs) == 1
    assert assistant_msgs[0].reasoning_content == ""
    wire = _serialize_msg(assistant_msgs[0])
    assert wire["reasoning_content"] == ""
