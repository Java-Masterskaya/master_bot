"""Моки внешних сервисов для стенда: Telegram, Яндекс 360 и LLM.

Управление через /ctl:
  GET  — что отправлено в мессенджеры и в LLM;
  POST {"channel": "telegram", "user": "777", "text": "/start"} — сообщение пользователя;
  POST {"channel": "telegram", "user": "777", "button": <кнопка из sent>} — нажатие кнопки;
  POST {"fail": ["telegram", "yandex360", "llm"]} — какие сервисы отвечают ошибкой.
"""

import json
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

LOCK = threading.Lock()
# Приложение помнит курсор между запусками, поэтому номера обновлений должны расти.
NEXT_ID = int(time.time())
UPDATES = {"telegram": [], "yandex360": []}
SENT = []
LLM_REQUESTS = []
FAIL = set()

LLM_ANSWERS = {
    "StructuringResponse": {
        "summary": "[MOCK] Проект",
        "goal": "[MOCK] Цель",
        "tasks": ["[MOCK] Каталог", "[MOCK] Отчёты"],
        "deadline": "3 месяца",
        "direction": "разработка",
    },
    "EvaluationResponse": {
        "assessment": [
            {"task": "[MOCK] Каталог", "category": "accept", "reason": "[MOCK] Типовая задача"},
            {"task": "[MOCK] Отчёты", "category": "clarify", "reason": "[MOCK] Нет состава"},
        ],
        "recommendation": "accept",
        "final_reasons": ["[MOCK] Это ответ заглушки, а не настоящая оценка"],
    },
    "QuestionGenerationResponse": {"questions": ["[MOCK] Сколько пользователей?"]},
    "GenerationResponse": {"draft_email": "[MOCK] Здравствуйте! Готовы взяться за проект."},
}


def next_id():
    global NEXT_ID
    NEXT_ID += 1
    return NEXT_ID


def telegram_update(event):
    user = {"id": int(event["user"]), "is_bot": False, "first_name": "Mock User"}
    message = {
        "message_id": next_id(),
        "date": int(time.time()),
        "chat": {"id": user["id"], "type": "private"},
    }
    if "button" in event:
        query = {"id": str(next_id()), "from": user, "message": message}
        return {"callback_query": {**query, "data": event["button"]["callback_data"]}}
    return {"message": {**message, "from": user, "text": event["text"]}}


def yandex_update(event):
    update = {
        "message_id": next_id(),
        "timestamp": int(time.time()),
        "chat": {"type": "private", "id": event["user"]},
        "from": {"id": event["user"], "display_name": "Mock User", "robot": False},
    }
    if "button" in event:
        directive = event["button"]["directives"][0]
        action = {"name": directive["name"], "payload": directive["payload"]}
        return {**update, "bot_request": {"server_action": action}}
    return {**update, "text": event["text"]}


def pending(channel, offset):
    with LOCK:
        return [update for update in UPDATES[channel] if update["update_id"] >= offset]


def remember(channel, body, rows):
    with LOCK:
        SENT.append(
            {
                "channel": channel,
                "chat_id": str(body["chat_id"]),
                "text": body["text"],
                "buttons": [button for row in rows for button in row],
            }
        )
        return next_id()


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, status, body):
        data = json.dumps(body, ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def body(self):
        if self.headers.get("Transfer-Encoding", "").lower() == "chunked":
            data = b""
            while size := int(self.rfile.readline().strip() or b"0", 16):
                data += self.rfile.read(size)
                self.rfile.readline()
            self.rfile.readline()
        else:
            data = self.rfile.read(int(self.headers.get("Content-Length") or 0))
        return json.loads(data or b"{}")

    def do_GET(self):
        self.route({})

    def do_POST(self):
        self.route(self.body())

    def route(self, body):
        if self.path == "/ctl":
            return self.control(body)
        if self.path.startswith("/telegram/"):
            return self.telegram(self.path.rsplit("/", 1)[-1], body)
        if self.path.startswith("/yandex360/"):
            return self.yandex(body)
        if self.path == "/llm/v1/chat/completions":
            return self.llm(body)
        return self.reply(404, {"error": "unknown path"})

    def control(self, body):
        if self.command == "GET":
            with LOCK:
                return self.reply(200, {"sent": SENT, "llm": LLM_REQUESTS, "fail": sorted(FAIL)})
        if "fail" in body:
            with LOCK:
                FAIL.clear()
                FAIL.update(body["fail"])
        else:
            convert = {"telegram": telegram_update, "yandex360": yandex_update}[body["channel"]]
            with LOCK:
                update = {"update_id": next_id(), **convert(body)}
                UPDATES[body["channel"]].append(update)
        return self.reply(200, {})

    def telegram(self, method, body):
        if "telegram" in FAIL:
            return self.reply(502, {"ok": False, "error_code": 502, "description": "Bad Gateway"})
        result = True
        if method == "getMe":
            result = {"id": 1, "is_bot": True, "first_name": "Mock", "username": "mock_bot"}
        elif method == "getUpdates":
            deadline = time.time() + 2
            result = pending("telegram", body.get("offset") or 0)
            while not result and time.time() < deadline:
                time.sleep(0.1)
                result = pending("telegram", body.get("offset") or 0)
        elif method == "sendMessage":
            rows = (body.get("reply_markup") or {}).get("inline_keyboard", [])
            result = {
                "message_id": remember("telegram", body, rows),
                "date": int(time.time()),
                "chat": {"id": int(body["chat_id"]), "type": "private"},
                "text": body["text"],
            }
        return self.reply(200, {"ok": True, "result": result})

    def yandex(self, body):
        if "yandex360" in FAIL:
            return self.reply(502, {"ok": False, "description": "Bad Gateway"})
        if "/messages/getUpdates/" in self.path:
            offset = int(self.path.split("offset=")[1].split("&")[0])
            return self.reply(200, {"ok": True, "updates": pending("yandex360", offset)})
        rows = (body.get("suggest_buttons") or {}).get("buttons", [])
        return self.reply(200, {"ok": True, "message_id": remember("yandex360", body, rows)})

    def llm(self, body):
        with LOCK:
            LLM_REQUESTS.append(body["messages"])
        if "llm" in FAIL:
            return self.reply(401, {"error": {"message": "mock failure"}})
        message = {"role": "assistant", "content": None}
        response_format = body.get("response_format") or {}
        if response_format.get("type") == "json_schema":
            answer = LLM_ANSWERS[response_format["json_schema"]["name"]]
            message["content"] = json.dumps(answer, ensure_ascii=False)
        else:
            name = body["tools"][0]["function"]["name"]
            arguments = json.dumps(LLM_ANSWERS[name], ensure_ascii=False)
            call = {"name": name, "arguments": arguments}
            message["tool_calls"] = [{"id": "mock", "type": "function", "function": call}]
        return self.reply(
            200,
            {
                "id": "mock",
                "object": "chat.completion",
                "created": int(time.time()),
                "model": body["model"],
                "choices": [{"index": 0, "message": message, "finish_reason": "stop"}],
                "usage": {"prompt_tokens": 100, "completion_tokens": 20, "total_tokens": 120},
            },
        )


if __name__ == "__main__":
    ThreadingHTTPServer(("0.0.0.0", 8090), Handler).serve_forever()
