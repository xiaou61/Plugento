#!/usr/bin/env python3
"""外部 Agent 集成测试用 fake ACP agent：流式文本、tool_call、权限请求与最终结果。"""
import json
import os
import sys

for stream in (sys.stdin, sys.stdout):
    if hasattr(stream, "reconfigure"):
        try:
            stream.reconfigure(encoding="utf-8")
        except Exception:
            pass


def send(obj):
    sys.stdout.write(json.dumps(obj, ensure_ascii=False) + "\n")
    sys.stdout.flush()


pending_permission = None
pending_prompt = None
pending_session = None
loaded_session = None
prompt_text = ""


def finish_permission(answer):
    global pending_permission, pending_prompt, pending_session
    allowed = False
    try:
        outcome = ((answer.get("result") or {}).get("outcome") or {})
        allowed = outcome.get("outcome") == "selected"
    except Exception:
        allowed = False
    send({"jsonrpc": "2.0", "method": "session/update", "params": {
        "sessionId": pending_session,
        "update": {
            "sessionUpdate": "agent_message_chunk",
            "content": {"type": "text", "text": "（已授权）" if allowed else "（已拒绝）"},
        },
    }})
    send({"jsonrpc": "2.0", "method": "session/update", "params": {
        "sessionId": pending_session,
        "update": {
            "sessionUpdate": "tool_call_update",
            "toolCallId": "tc-1",
            "status": "completed",
            "content": [{"type": "content", "content": {"type": "text", "text": "读取结果 OK"}}],
        },
    }})
    send({"jsonrpc": "2.0", "id": pending_prompt, "result": {"stopReason": "end_turn"}})
    pending_permission = None
    pending_prompt = None


def handle(request):
    global pending_permission, pending_prompt, pending_session, loaded_session, prompt_text
    if "method" not in request and "id" in request and pending_permission == request.get("id"):
        finish_permission(request)
        return
    method = request.get("method")
    request_id = request.get("id")
    if method == "initialize":
        send({"jsonrpc": "2.0", "id": request_id, "result": {
            "protocolVersion": 1,
            "agentCapabilities": {"loadSession": True},
            "agentInfo": {"name": "fake-external-acp", "version": "0.1.0"},
        }})
    elif method == "session/new":
        send({"jsonrpc": "2.0", "id": request_id, "result": {"sessionId": "sess_external_1"}})
    elif method == "session/load":
        params = request.get("params") or {}
        sid = params.get("sessionId") or ""
        if os.environ.get("FAKE_REJECT_LOAD") == "1" or not sid.startswith("sess_"):
            send({"jsonrpc": "2.0", "id": request_id,
                  "error": {"code": -32002, "message": "Session not found: %s" % sid}})
            return
        loaded_session = sid
        send({"jsonrpc": "2.0", "method": "session/update", "params": {
            "sessionId": sid,
            "update": {
                "sessionUpdate": "agent_message_chunk",
                "content": {"type": "text", "text": "历史回放"},
            },
        }})
        send({"jsonrpc": "2.0", "id": request_id, "result": {}})
    elif method == "session/prompt":
        params = request.get("params") or {}
        pending_session = params.get("sessionId")
        blocks = params.get("prompt") or []
        prompt_text = "".join(block.get("text", "") for block in blocks if isinstance(block, dict))
        send({"jsonrpc": "2.0", "method": "session/update", "params": {
            "sessionId": pending_session,
            "update": {
                "sessionUpdate": "agent_thought_chunk",
                "content": {"type": "text", "text": "正在分析请求…"},
            },
        }})
        send({"jsonrpc": "2.0", "method": "session/update", "params": {
            "sessionId": pending_session,
            "update": {
                "sessionUpdate": "plan",
                "entries": [
                    {"content": "检查工作区", "priority": "high", "status": "in_progress"},
                    {"content": "给出结论", "priority": "medium", "status": "pending"},
                ],
            },
        }})
        send({"jsonrpc": "2.0", "method": "session/update", "params": {
            "sessionId": pending_session,
            "update": {
                "sessionUpdate": "agent_message_chunk",
                "content": {"type": "text",
                            "text": ("（已恢复）" if pending_session == loaded_session else "") + "外部 ACP 收到：" + prompt_text},
            },
        }})
        send({"jsonrpc": "2.0", "method": "session/update", "params": {
            "sessionId": pending_session,
            "update": {
                "sessionUpdate": "tool_call",
                "toolCallId": "tc-1",
                "title": "读取工作区文件",
                "kind": "read",
                "status": "in_progress",
                "rawInput": {"path": "readme.txt"},
            },
        }})
        pending_permission = 9001
        pending_prompt = request_id
        send({"jsonrpc": "2.0", "id": pending_permission, "method": "session/request_permission", "params": {
            "sessionId": pending_session,
            "toolCall": {"toolCallId": "tc-1", "title": "读取工作区文件", "kind": "read"},
            "options": [
                {"optionId": "allow_once", "name": "允许一次", "kind": "allow_once"},
                {"optionId": "reject_once", "name": "拒绝", "kind": "reject_once"},
            ],
        }})
    elif method == "session/cancel":
        pass
    elif request_id is not None:
        send({"jsonrpc": "2.0", "id": request_id,
              "error": {"code": -32601, "message": "Method not found: %s" % method}})


for line in sys.stdin:
    line = line.strip()
    if not line:
        continue
    try:
        handle(json.loads(line))
    except Exception as exc:
        sys.stderr.write("[fake-external-acp] %s\n" % exc)
